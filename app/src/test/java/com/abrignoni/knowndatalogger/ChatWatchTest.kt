package com.abrignoni.knowndatalogger

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatWatchTest {
    private val w = 1080
    private fun l(t: String, top: Int, left: Boolean = true) =
        if (left) ShownText(t, 60, top, 600, top + 80) else ShownText(t, 480, top, 1020, top + 80)

    @Test fun theFirstLookIsABaseline() {
        val c = ChatWatch()
        assertTrue(c.look("chat", listOf(l("a", 100), l("b", 300, false)), w).isEmpty())
    }

    @Test fun aMessageArrivingAtTheBottomIsNewWithItsSide() {
        val c = ChatWatch()
        c.look("chat", listOf(l("a", 100), l("b", 300, false)), w)
        // The list moves up to make room, as it does when a message arrives.
        val got = c.look("chat", listOf(l("a", 20), l("b", 220, false), l("c", 420)), w)
        assertEquals(listOf(Appeared("c", "left")), got)
        assertTrue(c.look("chat", listOf(l("a", 20), l("b", 220, false), l("c", 420)), w).isEmpty())
    }

    @Test fun backOnTheChatSoonAfterAPickerWhatCameInIsNew() {
        // Telegram, Galaxy A16 5G (15 November 2026): the picture this phone sent was already in the chat on the
        // first look after the picker closed, and a new baseline swallowed it.
        val c = ChatWatch()
        c.look("chat", listOf(l("a", 100), l("b", 300, false)), w, true, 1_000)
        c.look("picker", listOf(l("photo 1", 200), l("photo 2", 400)), w, null, 20_000)
        val got = c.look("chat", listOf(l("a", 20), l("b", 220, false), l("Photo", 420, false)), w, true, 36_000)
        assertEquals(listOf(Appeared("Photo", "right")), got)
        assertTrue(c.lastLookReturned)
    }

    @Test fun backOnTheChatLongAfterLeavingItIsABaseline() {
        val c = ChatWatch()
        c.look("chat", listOf(l("a", 100), l("b", 300, false)), w, true, 1_000)
        c.look("picker", listOf(l("photo 1", 200)), w, null, 20_000)
        assertTrue(c.look("chat", listOf(l("a", 20), l("b", 220, false), l("Photo", 420, false)), w, true, 62_000).isEmpty())
        assertTrue(!c.lastLookReturned)
    }

    @Test fun aReturnWithoutTimesIsABaseline() {
        val c = ChatWatch()
        c.look("chat", listOf(l("a", 100)), w)
        c.look("picker", listOf(l("photo 1", 200)), w)
        assertTrue(c.look("chat", listOf(l("a", 20), l("Photo", 420, false)), w).isEmpty())
    }

    @Test fun linesRevealedByScrollingUpAreNotNew() {
        val c = ChatWatch()
        c.look("chat", listOf(l("m5", 100), l("m6", 300)), w)
        assertTrue(c.look("chat", listOf(l("m3", 100), l("m4", 300), l("m5", 500), l("m6", 700)), w).isEmpty())
    }

    @Test fun lineScrolledAwayAndBackIsNotNew() {
        val c = ChatWatch()
        c.look("chat", listOf(l("m5", 100), l("m6", 300)), w)
        c.look("chat", listOf(l("m3", 100), l("m4", 300)), w)
        assertTrue(c.look("chat", listOf(l("m5", 100), l("m6", 300)), w).isEmpty())
    }

    @Test fun aLookAwayFromTheNewestEndReportsAndLearnsNothing() {
        val c = ChatWatch()
        c.look("chat", listOf(l("a", 100), l("b", 300, false)), w, atNewest = true)
        val shown = listOf(l("a", 20), l("b", 220, false), l("c", 420))
        // Reading history: what comes into view is not arriving.
        assertTrue(c.look("chat", shown, w, atNewest = false).isEmpty())
        // Back at the newest end, a message that arrived meanwhile is still new.
        assertEquals(listOf(Appeared("c", "left")), c.look("chat", shown, w, atNewest = true))
    }

    @Test fun aTitleBarLineAboveMessagesThatDidNotMoveIsNotAnArrival() {
        val c = ChatWatch()
        val title = ShownText("Alex M", 171, 85, 360, 120)
        val old = listOf(l("m336", 161), l("m337", 239), l("m338", 321), l("m339", 434), l("m340", 547))
        c.look("chat", listOf(title) + old, w)
        // The message comes in below the old ones, which stay where they were; the title bar gains a status line.
        val got = c.look("chat", listOf(title, ShownText("Active now", 171, 120, 276, 148)) + old + l("m381", 704), w)
        assertEquals(listOf(Appeared("m381", "left")), got)
    }

    @Test fun aBaselineTakenAwayFromTheEndIsTakenAgainAtTheEnd() {
        val c = ChatWatch()
        // The chat reopened scrolled up, where it was left.
        c.look("chat", listOf(l("m10", 100), l("m11", 300)), w, atNewest = false)
        // The list jumps to its end: older messages below the first baseline are not arrivals.
        assertTrue(c.look("chat", listOf(l("m48", 100), l("m49", 300), l("m50", 500)), w, atNewest = true).isEmpty())
        // From there on, an arrival is new.
        assertEquals(listOf(Appeared("m51", "left")),
            c.look("chat", listOf(l("m49", 100), l("m50", 300), l("m51", 500)), w, atNewest = true))
    }

    @Test fun anOldMessageScrolledBackIntoViewIsNotNew() {
        val c = ChatWatch()
        c.look("chat", listOf(l("m30", 100), l("m31", 300)), w, atNewest = true)
        // Scrolled up past the baseline, then partway back down: older lines show below one already seen.
        assertTrue(c.look("chat", listOf(l("m28", 100), l("m29", 300)), w, atNewest = false).isEmpty())
        assertTrue(c.look("chat", listOf(l("m30", 100), l("m29", 300)), w, atNewest = false).isEmpty())
        assertTrue(c.look("chat", listOf(l("m30", 100), l("m31", 300)), w, atNewest = true).isEmpty())
    }

    @Test fun textOutsideTheListIsReportedAsSuch() {
        val c = ChatWatch()
        c.look("chat", listOf(ShownText("Alex", 200, 40, 500, 90, inList = false), l("a", 300)), w)
        val got = c.look("chat", listOf(ShownText("Alex", 200, 40, 500, 90, inList = false),
            ShownText("online", 200, 95, 400, 130, inList = false), l("a", 300)), w)
        assertEquals(listOf(Appeared("online", "left", inList = false)), got)
    }

    @Test fun aMessageTakesTheAuthorShownNearestAbove() {
        val authors = listOf("Motto" to 266, "Samsung" to 443, "Motto" to 683)
        assertEquals("Samsung", ChatWatch.authorAbove(503, authors))
        assertEquals("Motto", ChatWatch.authorAbove(743, authors))
        // A follow-up in a group has no author line of its own: the one above it still names it.
        assertEquals("Motto", ChatWatch.authorAbove(1200, authors))
        assertNull(ChatWatch.authorAbove(100, authors))
    }

    @Test fun anArrivedLineKeepsWhereItSatAndWhetherItIsALeaf() {
        val c = ChatWatch()
        c.look("chat", listOf(l("a", 100)), w)
        val got = c.look("chat", listOf(l("a", 20), ShownText("Motto, 10:12 AM", 0, 260, 1080, 392, leaf = false)), w)
        assertEquals(260, got.single().top)
        assertTrue(!got.single().leaf)
    }

    @Test fun aPassingStatusLineIsKnown() {
        for (t in listOf("Downloading", "Sending…", "sending...", "Uploading", "Waiting for network", "Tap to download", "SAVED", "Read",
                "Tap and hold to react", "Tap and hold to imagine with AI. Try it",
                "Seen", "Seen 6:40 AM", "Seen 6:40\u202fAM", "Seen just now", "Seen 5m ago", "Seen 12:05"))
            assertTrue(t, ChatWatch.isStatusOnly(t))
        for (t in listOf("Downloading the file now", "I am sending it", "Loading dock", "Test 12 sending", "Saved the file", "Read it later",
                "Tap and hold to react, then send it 2 times", "Seen it already", "Seen 6:40 AM at the park"))
            assertTrue(t, !ChatWatch.isStatusOnly(t))
    }

    @Test fun aTimeOrDateLineIsKnown() {
        for (t in listOf("8:21 AM", "8:21\u202fAM", "8:21 a.m.", "18:05", "Today", "Yesterday", "Saturday",
                "November 15", "November 15, 2026", "Now", "Just now", "5 min", "2h", "12 mins ago")) assertTrue(t, ChatWatch.isTimeOrDate(t))
        for (t in listOf("online", "Okay", "Test 29 delta", "Meet at 8:21 AM", "8:21 AM tomorrow", "May I?", "Now what", "5 more minutes"))
            assertTrue(t, !ChatWatch.isTimeOrDate(t))
    }

    @Test fun aSecondCopyOfTheSameTextCounts() {
        val c = ChatWatch()
        c.look("chat", listOf(l("ok", 100), l("x", 300, false)), w)
        assertEquals(listOf(Appeared("ok", "left")), c.look("chat", listOf(l("ok", 20), l("x", 220, false), l("ok", 420)), w))
    }

    @Test fun twoMessagesArrivingTogetherComeInOrder() {
        val c = ChatWatch()
        c.look("chat", listOf(l("a", 100)), w)
        assertEquals(listOf(Appeared("b", "left"), Appeared("c", "right")),
            c.look("chat", listOf(l("a", 100), l("b", 300), l("c", 500, false)), w))
    }

    @Test fun anotherScreenStartsAgainFromABaseline() {
        val c = ChatWatch()
        c.look("chat 1", listOf(l("a", 100)), w)
        assertTrue(c.look("chat 2", listOf(l("z", 100), l("y", 300)), w).isEmpty())
    }

    // Messenger: a title bar above the list and labelled buttons below it stay put on every look.
    private val chrome = listOf(ShownText("Chat title", 100, 20, 700, 80), ShownText("Open camera.", 100, 2000, 200, 2080),
        ShownText("Type a message", 220, 2000, 800, 2080))

    @Test fun theScreensFrameDoesNotHideAnArrival() {
        val c = ChatWatch()
        c.look("chat", chrome + listOf(l("a", 1500), l("b", 1700, false)), w)
        assertEquals(listOf(Appeared("c", "left")), c.look("chat", chrome + listOf(l("a", 1300), l("b", 1500, false), l("c", 1700)), w))
    }

    @Test fun theScreensFrameDoesNotLetAScrollRevealCount() {
        val c = ChatWatch()
        c.look("chat", chrome + listOf(l("m5", 300), l("m6", 500)), w)
        assertTrue(c.look("chat", chrome + listOf(l("m3", 300), l("m4", 500), l("m5", 700), l("m6", 900)), w).isEmpty())
    }

    @Test fun somethingAlreadySeenBelowANewMessageDoesNotHideIt() {
        // A read-receipt avatar moves down under the newest message.
        val c = ChatWatch()
        c.look("chat", chrome + listOf(l("a", 1300), l("b", 1500, false), ShownText("seen", 950, 1600, 1000, 1640)), w)
        assertEquals(listOf(Appeared("c", "left")),
            c.look("chat", chrome + listOf(l("a", 1100), l("b", 1300, false), l("c", 1500), ShownText("seen", 950, 1600, 1000, 1640)), w))
    }

    @Test fun aJumpThatReplacesTheWholeScreenIsNotArrivals() {
        val c = ChatWatch()
        c.look("chat", chrome + listOf(l("m8", 300), l("m9", 500)), w)
        assertTrue(c.look("chat", chrome + listOf(l("m1", 300), l("m2", 500)), w).isEmpty())
    }

    @Test fun theFirstMessageInAnEmptyChatStillCounts() {
        val c = ChatWatch()
        c.look("chat", chrome, w)
        assertEquals(listOf(Appeared("hi", "left")), c.look("chat", chrome + listOf(l("hi", 1700)), w))
    }

    @Test fun sideFollowsAppWalksRule() {
        assertEquals("left", ChatWatch.sideOf(ShownText("t", 60, 0, 600, 1), w))
        assertEquals("right", ChatWatch.sideOf(ShownText("t", 480, 0, 1020, 1), w))
        assertEquals("across", ChatWatch.sideOf(ShownText("t", 20, 0, 1060, 1), w))
    }

    @Test fun aBubbleWithEvenGapsTakesTheSideOfTheBubblesItLinesUpWith() {
        // Instagram, Galaxy A16 5G: received bubbles start at 158 after the avatar; a wide one ended at 911 of 1080.
        val wide = ShownText("Test 764 kilo lima", 158, 981, 911, 1145)
        assertEquals("across", ChatWatch.sideOf(wide, w))
        assertEquals("left", ChatWatch.sideAmong(wide, w, setOf(158), setOf(1057)))
        // Lined up with nothing that has a side, or with both, it stays across (a day line, a full-width cell).
        assertEquals("across", ChatWatch.sideAmong(wide, w, emptySet(), setOf(1057)))
        assertEquals("across", ChatWatch.sideAmong(wide, w, setOf(158), setOf(911)))
        val day = ShownText("Today", 0, 10, 1080, 40)
        assertEquals("across", ChatWatch.sideAmong(day, w, setOf(158), setOf(1057)))
    }

    @Test fun aWideBubbleIsLeftWhenOnlyAnEarlierLookShowedTheLeftEdge() {
        // Round 5: by the time 780 came in, the only other received bubble on screen (778) was wide too.
        val c = ChatWatch()
        c.look("chat", listOf(ShownText("Test 776 short", 158, 100, 600, 200), ShownText("Test 777 x", 294, 220, 1057, 320)), w)
        val now = listOf(ShownText("Test 777 x", 294, 0, 1057, 100), ShownText("Test 778 wide", 158, 120, 908, 280),
            ShownText("Test 779 y", 313, 300, 1057, 400))
        c.look("chat", now, w)
        val got = c.look("chat", now + ShownText("Test 780 wide too", 158, 420, 924, 580), w)
        assertEquals(listOf(Appeared("Test 780 wide too", "left")), got)
    }

    @Test fun anArrivingWideBubbleIsLeft() {
        val c = ChatWatch()
        val before = listOf(ShownText("Test 762 india", 158, 207, 823, 371), ShownText("Test 763 juliett", 311, 405, 1057, 947))
        c.look("chat", before, w)
        val got = c.look("chat", before + ShownText("Test 764 kilo lima", 158, 981, 911, 1145), w)
        assertEquals(listOf(Appeared("Test 764 kilo lima", "left")), got)
    }
}

class TextAppearedRuleTest {
    private val shipped = parseRules(java.io.File("src/main/assets/rules/default.json").readText())

    @Test fun telegramsCellsAreLabelledByTheirOwnWords() {
        // Telegram 13.2.2 (Galaxy A16 5G and moto g play, 15 November 2026): full-width cells that say which way they went.
        val received = "Test 102 golf hotel\nReceived at 12:29 AM"
        val sent = "Test 101 foxtrot golf\nSent at 12:29 AM, Seen"
        assertEquals("received_message", Rules.match(shipped, "org.telegram.messenger", RuleEvent.TEXT_APPEARED, null, received)?.action)
        assertEquals("sent_message", Rules.match(shipped, "org.telegram.messenger", RuleEvent.TEXT_APPEARED, null, sent)?.action)
        assertEquals("line_before_label", Rules.match(shipped, "org.telegram.messenger", RuleEvent.TEXT_APPEARED, null, sent)?.content)
        assertEquals(null, Rules.match(shipped, "org.telegram.messenger", RuleEvent.TEXT_APPEARED, null, "Sent at the shop"))
        assertEquals(null, Rules.match(shipped, "org.telegram.messenger", RuleEvent.TEXT_APPEARED, null, "Test 103\nEdited"))
        // An edited cell reads "Sent at edited 5:34 AM" or "Sent at edited at 5:34 AM" (Telegram 13.2.2 timeString,
        // EditedMessage and PmEditedTodayAt): not a new message, so no rule matches it.
        for (edited in listOf("Test 103\nSent at edited 5:34 AM, Seen", "Test 103\nSent at edited at 5:34 AM, Not seen",
                "Test 104\nReceived at edited 5:34 AM", "Test 104\nReceived at edited yesterday at 5:34 AM"))
            assertEquals(edited, null, Rules.match(shipped, "org.telegram.messenger", RuleEvent.TEXT_APPEARED, null, edited))
        assertEquals(null, Rules.match(shipped, "org.telegram.messenger", RuleEvent.TAP, null, received))
        assertEquals(null, Rules.match(shipped, "com.example", RuleEvent.TEXT_APPEARED, null, received))
    }

    @Test fun aSentLineThatChangesInPlaceKeepsOneKey() {
        // The line is rewritten once the other side reads it; the message is the same one.
        val rule = Rules.match(shipped, "org.telegram.messenger", RuleEvent.TEXT_APPEARED, null, "a\nSent at 5:34 AM, Not seen")!!
        val notSeen = Rules.lineKey(rule, "Test 101 foxtrot golf\nSent at 5:34 AM, Not seen")
        assertEquals(notSeen, Rules.lineKey(rule, "Test 101 foxtrot golf\nSent at 5:34 AM, Seen"))
        assertEquals("telegram_send|Test 101 foxtrot golf\nSent at 5:34", notSeen)
        // Another message, or the same words sent at another time, is another key. A 24-hour clock works too.
        assertNotEquals(notSeen, Rules.lineKey(rule, "Test 102 golf hotel\nSent at 5:34 AM, Seen"))
        assertNotEquals(notSeen, Rules.lineKey(rule, "Test 101 foxtrot golf\nSent at 5:35 AM, Seen"))
        assertEquals("telegram_send|ok\nSent at 17:34", Rules.lineKey(rule, "ok\nSent at 17:34, Seen"))
        val noRegex = Rule("r", "p", "p:id/x", null, "took_photo", null, null)
        assertNull(Rules.lineKey(noRegex, "anything"))
    }

    @Test fun telegramsLabelIsNotPartOfTheMessage() {
        // Telegram 13.2.2 (ChatMessageAccessibilityNodeProvider): the message, then "\nSent at <time>, Seen|Not seen"
        // or "\nReceived at <time>", then optional lines (replies, reactions, views).
        val send = Rules.match(shipped, "org.telegram.messenger", RuleEvent.TEXT_APPEARED, null, "a\nSent at 5:34 AM, Seen")!!
        val receive = Rules.match(shipped, "org.telegram.messenger", RuleEvent.TEXT_APPEARED, null, "a\nReceived at 5:34 AM")!!
        assertEquals("Test 102 golf hotel" to "Received at 12:29 AM", Rules.splitAtLabel(receive, "Test 102 golf hotel\nReceived at 12:29 AM"))
        assertEquals("Test 101 foxtrot" to "Sent at 5:34 AM, Not seen", Rules.splitAtLabel(send, "Test 101 foxtrot\nSent at 5:34 AM, Not seen"))
        assertEquals("Test 101 foxtrot" to "Sent at 17:34, Seen", Rules.splitAtLabel(send, "Test 101 foxtrot\nSent at 17:34, Seen"))
        // A line after the label (a reaction can name a person) is not kept; a message of two lines stays whole.
        assertEquals("Test 103\nsecond line" to "Sent at 5:34 AM, Seen",
            Rules.splitAtLabel(send, "Test 103\nsecond line\nSent at 5:34 AM, Seen\nInvented Name reacted with a heart\n"))
        // The last match is the label, so a message that quotes the label's words keeps them.
        assertEquals("look\nSent at 4:00 PM, Seen" to "Sent at 5:34 AM, Not seen",
            Rules.splitAtLabel(send, "look\nSent at 4:00 PM, Seen\nSent at 5:34 AM, Not seen"))
        assertEquals(null, Rules.splitAtLabel(send, "no label here"))
        assertEquals(null to "Sent at 5:34 AM, Seen", Rules.splitAtLabel(send, "\nSent at 5:34 AM, Seen"))
    }

    @Test fun aTelegramLabelGoesToTheDetailAndTheMessageToTheContent() {
        val j = WatchJudge(); j.rules = shipped
        val pkg = "org.telegram.messenger"
        fun l(t: String, top: Int) = ShownText(t, 0, top, 720, top + 100)
        j.look(0, pkg, "chat", 720, true, listOf(l("Test 100 alpha\nReceived at 5:30 AM", 100)), emptyList())
        val out = j.look(1000, pkg, "chat", 720, true, listOf(l("Test 100 alpha\nReceived at 5:30 AM", 100),
            l("Test 104 bravo\nReceived at 5:33 AM", 300), l("Test 105 charlie\nSent at 5:34 AM, Not seen", 500)), emptyList())
        val labels = out.filterIsInstance<WatchJudge.Out.Label>()
        assertEquals(listOf("received_message" to "Test 104 bravo", "sent_message" to "Test 105 charlie"), labels.map { it.action to it.content })
        assertEquals(listOf("auto rule telegram_receive: label Received at 5:33 AM", "auto rule telegram_send: label Sent at 5:34 AM, Not seen"),
            labels.map { it.detail })
        // The raw row keeps the whole line.
        assertTrue(out.filterIsInstance<WatchJudge.Out.Raw>().any { it.content == "Test 105 charlie\nSent at 5:34 AM, Not seen" })
    }

    // Messenger 587.0.0.54.96: each message's line is the name, the message and a fixed hint, on both sides.
    private val hint = ", double tap to see sent/receive date and time, double tap and hold to react on message"

    @Test fun messengersMessageIsReadOutOfItsLine() {
        val pkg = "com.facebook.orca"
        assertEquals("Test 101 foxtrot", Rules.messageText(shipped, pkg, "Sam, Test 101 foxtrot$hint"))
        // A message holding commas, or two lines, stays whole; only the first comma ends the name.
        assertEquals("Test 102, golf, hotel", Rules.messageText(shipped, pkg, "Sam, Test 102, golf, hotel$hint"))
        assertEquals("Test 103\nsecond line", Rules.messageText(shipped, pkg, "Sam, Test 103\nsecond line$hint"))
        // No hint, no name, another app or a blank message: no message is read, and the line is used as it is.
        assertEquals(null, Rules.messageText(shipped, pkg, "Sam, Test 104 india"))
        assertEquals(null, Rules.messageText(shipped, pkg, "Test 105 juliett$hint"))
        assertEquals(null, Rules.messageText(shipped, "com.example.chat", "Sam, Test 106$hint"))
        assertEquals(null, Rules.messageText(shipped, pkg, "Sam,  $hint"))
        // It is not a text_appeared rule: it labels nothing by itself.
        assertEquals(null, Rules.match(shipped, pkg, RuleEvent.TEXT_APPEARED, null, "Sam, Test 107$hint"))
    }

    @Test fun messengerLabelsCarryTheMessageAndTheRawRowTheWholeLine() {
        val j = WatchJudge(); j.rules = shipped
        val pkg = "com.facebook.orca"
        fun l(t: String, top: Int, left: Int) = ShownText(t, left, top, left + 400, top + 100)
        j.look(0, pkg, "chat", 720, true, listOf(l("Sam, Test 200 alpha$hint", 100, 36)), emptyList())
        j.rememberOwn("Test 202 charlie", 1000)
        val out = j.look(2000, pkg, "chat", 720, true, listOf(l("Sam, Test 200 alpha$hint", 100, 36),
            l("Sam, Test 201 bravo$hint", 300, 36), l("Sam, Test 202 charlie$hint", 500, 300)), emptyList())
        val labels = out.filterIsInstance<WatchJudge.Out.Label>()
        // The side still decides a received message, and the typed text a sent one.
        assertEquals(listOf("received_message" to "Test 201 bravo", "sent_message" to "Test 202 charlie"), labels.map { it.action to it.content })
        assertEquals(listOf("auto: text appeared on the left of an open screen", "auto rule messenger_send"), labels.map { it.detail })
        val raws = out.filterIsInstance<WatchJudge.Out.Raw>().map { it.content }
        assertTrue(raws.contains("Sam, Test 201 bravo$hint"))
        assertTrue(raws.contains("Sam, Test 202 charlie$hint"))
    }

    @Test fun aMessageTextRuleNeedsAGroup() {
        val ok = """{"rules":[{"id":"m","package":"p","event":"message_text","label_regex":"^[^,]+, (.+), hint$","action":"received_message"}]}"""
        val noGroup = """{"rules":[{"id":"m","package":"p","event":"message_text","label_regex":"hint$","action":"received_message"}]}"""
        val noPattern = """{"rules":[{"id":"m","package":"p","event":"message_text","view_id":"p:id/x","action":"received_message"}]}"""
        assertEquals(RuleEvent.MESSAGE_TEXT, readRulesForImport(ok).rules.single().event)
        assertEquals(1, readRulesForImport(noGroup).skipped)
        assertEquals(1, readRulesForImport(noPattern).skipped)
    }

    @Test fun aLineBeforeLabelRuleCanBeImported() {
        val f = """{"version":1,"rules":[{"id":"r","package":"p","event":"text_appeared","label_regex":"\\nReceived at","action":"received_message","content":"line_before_label"}]}"""
        assertEquals("line_before_label", readRulesForImport(f).rules.single().content)
        val unknown = """{"version":1,"rules":[{"id":"r","package":"p","event":"text_appeared","label_regex":"x","action":"received_message","content":"lines"}]}"""
        assertEquals(1, readRulesForImport(unknown).skipped)
    }

    @Test fun aTextAppearedRuleWithLineContentCanBeImported() {
        val f = """{"version":1,"rules":[{"id":"r","package":"p","event":"text_appeared","label_regex":"Received at","action":"received_message","content":"line"}]}"""
        val read = readRulesForImport(f)
        assertEquals(0, read.skipped)
        assertEquals(RuleEvent.TEXT_APPEARED, read.rules.single().event)
    }

    @Test fun aMessageAuthorRuleNeedsAnAuthorViewOrPattern() {
        val ok = """{"rules":[{"id":"d","package":"com.discord","event":"message_author","view_id":"com.discord:id/author_name","action":"received_message","content":"line"}]}"""
        val byWords = """{"rules":[{"id":"d","package":"com.snapchat.android","event":"message_author","label_regex":"ME","action":"received_message"}]}"""
        val neither = """{"rules":[{"id":"d","package":"com.discord","event":"message_author","action":"received_message"}]}"""
        assertEquals(RuleEvent.MESSAGE_AUTHOR, readRulesForImport(ok).rules.single().event)
        assertEquals(0, readRulesForImport(byWords).skipped)
        assertEquals(1, readRulesForImport(neither).skipped)
    }
}
