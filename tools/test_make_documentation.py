"""Tests for make_documentation.py on a synthetic export. Run: python3 -m unittest discover -s tools"""
import hashlib
import json
import os
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.dirname(__file__))
import make_documentation as md  # noqa: E402
from openpyxl import load_workbook  # noqa: E402


def row(seq, eid, action, kind="action", rev=0, **kw):
    r = {"schema": 2, "seq": seq, "entry_id": eid, "revision_n": rev, "kind": kind, "scenario_id": "sc",
         "device_label": "phoneA", "profile_id": 1, "utc_ms": 1794146400000 + seq * 1000, "tz_id": "America/New_York",
         "tz_offset_min": -300, "elapsed_ms": 1000 + seq, "boot_count": 2, "boot_wall_ms": 0, "network_time_ms": None,
         "gnss_time_ms": None, "time_quality": "exact", "window_s": None, "edited_utc_ms": 0,
         "app_package": "com.example.chat", "app_version": "1", "account": None, "action": action, "content": None,
         "counterpart": None, "direction": None, "conversation_id": None, "refers_to": None, "expected_artifacts": [],
         "detail": None, "source": "manual", "reviewed": True, "screenshot": None}
    r.update(kw)
    return r


def make_export(tmp, rows, shot_bytes=b"png", tamper=False):
    d = os.path.join(tmp, "kdl_sc_phoneA_x")
    os.makedirs(os.path.join(d, "screens"))
    data = "".join(json.dumps(r) + "\n" for r in rows).encode()
    with open(os.path.join(d, "actions.jsonl"), "wb") as f:
        f.write(data)
    with open(os.path.join(d, "screens", "s1.png"), "wb") as f:
        f.write(shot_bytes + (b"x" if tamper else b""))
    manifest = {"scenario_id": "sc", "device_label": "phoneA", "profiles": [{"model": "Test"}],
                "apps_under_test": [{"package": "com.example.chat", "label": "Chat"}],
                "files": {"actions.jsonl": {"sha256": hashlib.sha256(data).hexdigest()}},
                "screenshots": [{"entry_id": "a", "file": "s1.png", "status": "ok",
                                 "sha256_at_capture": hashlib.sha256(shot_bytes).hexdigest()}]}
    with open(os.path.join(d, "manifest.json"), "w") as f:
        json.dump(manifest, f)
    return d


class DocTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.mkdtemp()
        self.rows = [
            row(1, "a", "sent_message", content="=HYPERLINK(\"http://x\")", source="auto_rule", reviewed=False),
            # A revision keeps the original action time, as the app does.
            row(2, "a", "sent_message", rev=1, content="=HYPERLINK(\"http://x\")", source="auto_rule", reviewed=True,
                utc_ms=1794146401000, elapsed_ms=1001),
            row(3, "b", "deleted_message"),
            row(4, "b", "deleted_message", kind="tombstone", rev=1),
            row(5, "m", "mark", kind="auto_event", source="mark"),
            row(6, "c", "took_photo", app_package=None),
        ]

    def test_sheets_current_rows_and_text_cells(self):
        d = make_export(self.tmp, self.rows)
        out = os.path.join(self.tmp, "doc.xlsx")
        info = md.build([md.load_export(d)], out)
        wb = load_workbook(out)
        self.assertIn("Chat", wb.sheetnames)
        self.assertIn("Device and system", wb.sheetnames)
        chat = list(wb["Chat"].iter_rows(min_row=2, values_only=True))
        self.assertEqual(1, len(chat))                       # tombstoned entry gone, one revision shown
        self.assertEqual("yes", chat[0][12])                 # accepted revision
        self.assertTrue(chat[0][5].startswith("=HYPERLINK"))  # kept as text
        self.assertEqual("s", wb["Chat"].cell(row=2, column=6).data_type)
        self.assertEqual("2026-11-08", chat[0][1])
        self.assertEqual("09:00:01", chat[0][2])
        self.assertEqual("UTC-05:00", chat[0][3])
        review = list(wb["Needs review"].iter_rows(min_row=2, values_only=True))
        self.assertEqual(["mark without a label"], [r[6] for r in review])
        self.assertEqual(2, info["actions"])

    def test_hash_checks(self):
        d = make_export(self.tmp, self.rows, tamper=True)
        e = md.load_export(d)
        self.assertTrue(any("MISMATCH" in v for _, v in e["checks"]))
        with open(os.path.join(d, "actions.jsonl"), "ab") as f:
            f.write(b"\n")
        e = md.load_export(d)
        self.assertTrue(any(k == "actions.jsonl sha256" and "MISMATCH" in v for k, v in e["checks"]))

    def _with_tree(self, tree_on_disk=b"<hierarchy/>", chained_tree=b"<hierarchy/>", chained_shot=b"png"):
        """An export with a view tree and the capture_files row that puts both file hashes in the chain."""
        sha = lambda x: hashlib.sha256(x).hexdigest()
        detail = json.dumps({"entry_id": "a", "screenshot": {"file": "s1.png", "sha256": sha(chained_shot), "status": "ok"},
                             "view_tree": {"file": "a.xml", "sha256": sha(chained_tree), "status": "ok"}})
        rows = self.rows + [row(7, "f", "capture_files", kind="system_event", detail=detail, source="system")]
        d = make_export(self.tmp, rows)
        os.makedirs(os.path.join(d, "trees"))
        with open(os.path.join(d, "trees", "a.xml"), "wb") as f:
            f.write(tree_on_disk)
        with open(os.path.join(d, "manifest.json")) as f:
            m = json.load(f)
        m["view_trees"] = [{"entry_id": "a", "file": "a.xml", "status": "ok", "sha256_at_capture": sha(b"<hierarchy/>")}]
        with open(os.path.join(d, "manifest.json"), "w") as f:
            json.dump(m, f)
        return dict(md.load_export(d)["checks"])

    def test_view_tree_and_chained_file_hashes_are_checked(self):
        checks = self._with_tree()
        self.assertEqual(checks["view trees"], "1 file(s), 1 listed")
        self.assertEqual(checks["files against chained rows"], "2 of 2 match")
        self.assertFalse(any(md.failed(v) for v in checks.values()))

    def test_a_mark_with_hashed_files_still_needs_a_label(self):
        # The capture_files row names the mark in its detail, not in refers_to, so it is not taken for a label.
        detail = json.dumps({"entry_id": "m", "screenshot": {"file": "s1.png", "sha256": "0", "status": "ok"}})
        rows = self.rows + [row(7, "f", "capture_files", kind="system_event", detail=detail, source="system")]
        why = [w for r, w in md.pending_review(md.current(rows)) if r["entry_id"] == "m"]
        self.assertEqual(why, ["mark without a label"])

    def test_a_changed_view_tree_is_caught_twice(self):
        checks = self._with_tree(tree_on_disk=b"<hierarchy>edited</hierarchy>")
        self.assertIn("MISMATCH", checks["view tree a.xml"])            # against the manifest
        self.assertIn("MISMATCH", checks["chained view_tree a.xml"])    # against the row in the chain
        self.assertEqual(checks["files against chained rows"], "1 of 2 match")

    def test_a_file_swapped_together_with_its_manifest_hash_is_still_caught_by_the_chain(self):
        # The manifest is not in the chain. A file replaced along with its manifest hash passes the
        # manifest check; only the chained row gives it away.
        checks = self._with_tree(chained_shot=b"the picture as it was captured")
        self.assertNotIn("screenshot s1.png", checks)
        self.assertIn("MISMATCH", checks["chained screenshot s1.png"])

    def test_screen_text_sheet_lists_the_tree_lines_in_screen_order_under_the_label(self):
        xml = ("<hierarchy><node text='second line' content-desc='' bounds='[0,300][9,340]' package='com.example.chat'/>"
               "<node text='first line' content-desc='said by A' bounds='[0,100][9,140]' package='com.example.chat'/>"
               "<node text='' bounds='[0,0][9,9]' package='com.example.chat'/></hierarchy>").encode()
        rows = self.rows + [row(7, "lab", "sent_message", refers_to="m", content="x")]
        d = make_export(self.tmp, rows)
        os.makedirs(os.path.join(d, "trees"))
        with open(os.path.join(d, "trees", "m.xml"), "wb") as f:
            f.write(xml)
        with open(os.path.join(d, "manifest.json")) as f:
            m = json.load(f)
        m["view_trees"] = [{"entry_id": "m", "file": "m.xml", "status": "ok", "sha256_at_capture": hashlib.sha256(xml).hexdigest()}]
        with open(os.path.join(d, "manifest.json"), "w") as f:
            json.dump(m, f)
        out = os.path.join(self.tmp, "doc.xlsx")
        info = md.build([md.load_export(d)], out)
        self.assertEqual(info["screen_text"], 2)
        ws = load_workbook(out)["Screen text"]
        got = [[c.value for c in r] for r in ws.iter_rows(min_row=2)]
        self.assertEqual([g[6] for g in got], ["first line", "second line"])
        self.assertEqual(got[0][7], "said by A")
        self.assertTrue(got[0][10].endswith("m.xml"))
        self.assertEqual(ws.cell(row=2, column=11).hyperlink.target, got[0][10])

    def test_export_without_view_trees_reports_nothing_about_them(self):
        self.assertNotIn("Screen text", load_workbook(self._doc()).sheetnames)

    def _doc(self):
        out = os.path.join(self.tmp, "plain.xlsx")
        md.build([md.load_export(make_export(self.tmp, self.rows))], out)
        return out

    def test_export_without_view_trees_reports_no_checks_about_them(self):
        checks = dict(md.load_export(make_export(self.tmp, self.rows))["checks"])
        self.assertNotIn("view trees", checks)
        self.assertNotIn("files against chained rows", checks)

    def test_order_follows_device_clock_not_wall_clock(self):
        rows = [row(1, "x", "first", utc_ms=1794146500000, elapsed_ms=10),   # clock set forward before it
                row(2, "y", "second", utc_ms=1794146400000, elapsed_ms=20)]
        d = make_export(self.tmp, rows)
        out = os.path.join(self.tmp, "o.xlsx")
        md.build([md.load_export(d)], out)
        chat = list(load_workbook(out)["Chat"].iter_rows(min_row=2, values_only=True))
        self.assertEqual(["first", "second"], [r[4] for r in chat])

    def test_mark_label_gets_mark_screenshot_and_control_chars_survive(self):
        rows = [row(1, "a", "mark", kind="auto_event", source="mark"),
                row(2, "lab", "sent_media", refers_to="a", source="mark", content="bell\x07here")]
        d = make_export(self.tmp, rows)
        out = os.path.join(self.tmp, "o.xlsx")
        md.build([md.load_export(d)], out)
        wb = load_workbook(out)
        chat = list(wb["Chat"].iter_rows(min_row=2, values_only=True))
        self.assertTrue(chat[0][13].endswith("s1.png"))
        self.assertEqual("bell[U+0007]here", chat[0][5])
        ev = list(wb["Captured events"].iter_rows(min_row=2, values_only=True))
        self.assertTrue(ev[0][8].endswith("s1.png"))

    def test_capture_pauses_are_paired_and_summarized(self):
        sys_row = dict(kind="system_event", source="system", app_package=None)
        rows = [row(1, "c1", "capture_service_connected", elapsed_ms=100, **sys_row),
                row(10, "s1", "capture_session_start", elapsed_ms=500, **sys_row),
                row(2, "d1", "capture_service_disconnected", elapsed_ms=1000, **sys_row),
                row(3, "c2", "capture_service_connected", elapsed_ms=2500, **sys_row),
                row(11, "s2", "capture_session_stop", elapsed_ms=2800, **sys_row),
                row(4, "d2", "capture_service_disconnected", elapsed_ms=3000, **sys_row),
                row(5, "c3", "capture_service_connected", elapsed_ms=3500, **sys_row),
                row(6, "c4", "capture_service_connected", elapsed_ms=4000, **sys_row),   # killed, no disconnect
                row(7, "d3", "capture_service_disconnected", elapsed_ms=5000, **sys_row),
                row(8, "c5", "capture_service_connected", elapsed_ms=50, boot_count=3, **sys_row),  # after reboot
                row(9, "d4", "capture_service_disconnected", elapsed_ms=90, boot_count=3, **sys_row)]
        pauses, unexplained = md.capture_pauses(md.current(rows))
        self.assertEqual([1.5, 0.5, None, None], [p[2] for p in pauses])
        self.assertIsNone(pauses[3][1])
        self.assertEqual(1, unexplained)
        self.assertEqual([True, False, False, False], [p[0]["_in_session"] for p in pauses])
        d = make_export(self.tmp, rows)
        out = os.path.join(self.tmp, "p.xlsx")
        md.build([md.load_export(d)], out)
        wb = load_workbook(out)
        summary = [r[1] for r in wb["Scenario"].iter_rows(values_only=True) if r[0] == "Capture pauses"][0]
        self.assertTrue(summary.startswith("1 pause(s) during a capture session (1.5 s in total, longest 1.5 s); "
                                           "4 in all (2.0 s, longest 1.5 s)"), summary)
        self.assertIn("1 not reconnected", summary)
        self.assertIn("1 across a reboot", summary)
        self.assertIn("1 reconnect(s) with no recorded disconnect", summary)
        scen = [str(r[1] or "") for r in wb["Scenario"].iter_rows(values_only=True)]
        self.assertFalse(any(v.startswith("capture_service") for v in scen))
        self.assertEqual(4, wb["Capture pauses"].max_row - 1)

    def test_each_session_shows_the_build_it_ran_under(self):
        sys_row = dict(kind="system_event", source="system", app_package=None)
        commit = "4702a96" + "0" * 33
        detail = ("reason=session_start; version_name=0.5.1; version_code=8; last_update_ms=1794146000000; "
                  f"commit={commit}; dirty=true; rules_sha256={'a' * 64}; bundled_rules=40; local_rules=0")
        changed = detail.replace("reason=session_start", "reason=build_changed").replace("dirty=true", "dirty=false")
        rows = [row(1, "s1", "capture_session_start", **sys_row),   # from a build without logger_build rows
                row(2, "s2", "capture_session_stop", **sys_row),
                row(3, "s3", "capture_session_start", **sys_row),
                row(4, "b1", "logger_build", detail=detail, **sys_row),
                row(5, "b2", "logger_build", detail=changed, **sys_row),
                row(6, "s4", "capture_session_stop", **sys_row)]
        sessions = md.session_builds(md.current(rows))
        self.assertEqual([0, 2], [len(b) for _, _, b in sessions])
        self.assertEqual("build_changed", sessions[1][2][1][1]["reason"])
        d = make_export(self.tmp, rows)
        out = os.path.join(self.tmp, "b.xlsx")
        md.build([md.load_export(d)], out)
        lines = [(str(k or ""), str(v or "")) for k, v in load_workbook(out)["Scenario"].iter_rows(values_only=True)]
        self.assertTrue(any(k == "Logger at export" for k, _ in lines))
        sess = [(k, v) for k, v in lines if k.startswith("Session ")]
        self.assertEqual(md.NO_BUILD_ROW, sess[0][1])
        self.assertEqual("0.5.1 (code 8), commit 4702a9600000 with uncommitted changes, installed 2026-11-08 13:53:20 UTC, "
                         f"rules {'a' * 12} (40 bundled, 0 local)", sess[1][1])
        later = [v for k, v in lines if k.startswith("  ")]
        self.assertEqual(1, len(later))
        self.assertTrue(later[0].startswith("build_changed: 0.5.1 (code 8), commit 4702a9600000, installed"), later[0])

    def test_a_session_updated_mid_way_has_no_start_build(self):
        sys_row = dict(kind="system_event", source="system", app_package=None)
        detail = ("reason=build_changed; version_name=0.7.0; version_code=10; last_update_ms=unknown; "
                  "commit=unknown; dirty=unknown; rules_sha256=c; bundled_rules=1; local_rules=0")
        rows = [row(1, "s1", "capture_session_start", **sys_row),
                row(2, "b1", "logger_build", detail=detail, **sys_row),
                row(3, "s2", "capture_session_stop", **sys_row)]
        self.assertIsNone(md.start_build(md.session_builds(md.current(rows))[0][2]))
        d = make_export(self.tmp, rows)
        out = os.path.join(self.tmp, "u.xlsx")
        md.build([md.load_export(d)], out)
        lines = [(str(k or ""), str(v or "")) for k, v in load_workbook(out)["Scenario"].iter_rows(values_only=True)]
        self.assertEqual([md.NO_START_BUILD], [v for k, v in lines if k.startswith("Session ")])
        self.assertEqual(["build_changed: 0.7.0 (code 10), commit not recorded, rules c (1 bundled, 0 local)"],
                         [v for k, v in lines if k.startswith("  ")])

    def test_build_text_without_a_commit(self):
        f = md.parse_build_detail("reason=session_start; version_name=0.7.0; version_code=10; last_update_ms=unknown; "
                                  "commit=unknown; dirty=unknown; rules_sha256=b; bundled_rules=1; local_rules=2")
        self.assertEqual("0.7.0 (code 10), commit not recorded, rules b (1 bundled, 2 local)", md.build_text(f))

    def test_chain_vector_matches_kotlin(self):
        r = {"account": None, "action": "sent_message", "app_package": "com.example.chat", "app_version": "1.2",
             "boot_count": 3, "content": "H\u00e9 \"q\" \\ line\nnext \U0001F600 bell\u0007 del\u007f", "conversation_id": None,
             "counterpart": "phone B", "detail": None, "device_label": "phoneA", "direction": "out",
             "edited_utc_ms": 1700000000500, "elapsed_ms": 123456, "entry_id": "e1", "expected_artifacts": ["aleapp:x", "y"],
             "gnss_time_ms": None, "kind": "action", "network_time_ms": 1700000000000, "prev_hash": "abc", "profile_id": 1,
             "refers_to": None, "revision_n": 0, "reviewed": True, "scenario_id": "sc", "seq": 7, "source": "manual",
             "time_quality": "exact", "tz_id": "America/New_York", "tz_offset_min": -300, "utc_ms": 1700000000123,
             "window_s": 5.894}
        # Same vector as ChainTest.canonicalMatchesPython in the app.
        self.assertEqual("23843a77b64530aba2b30d3ddaac1b19013cfcf924101dd6e799fef6ae99ac44",
                         hashlib.sha256(md.chain_canonical(r).encode("ascii")).hexdigest())

    def _chained(self, rows):
        prev = ""
        for r in sorted(rows, key=lambda x: x["seq"]):
            r["prev_hash"] = prev
            r["row_hash"] = hashlib.sha256(md.chain_canonical(r).encode("ascii")).hexdigest()
            prev = r["row_hash"]
        return rows

    def test_verify_chain(self):
        rows = self._chained([row(i, f"e{i}", "a", content=f"c{i}") for i in range(1, 6)])
        self.assertTrue(md.verify_chain(rows)[0].startswith("intact, 5 rows"))
        edited = [dict(r) for r in rows]; edited[2]["content"] = "changed"
        self.assertEqual(3, md.verify_chain(edited)[1])
        removed = [dict(r) for r in rows if r["seq"] != 2]
        self.assertEqual(3, md.verify_chain(removed)[1])
        self.assertTrue(md.verify_chain([row(1, "x", "a")])[0].startswith("not present"))

    def test_chain_check_catches_rows_cut_from_the_end(self):
        rows = self._chained([row(i, f"e{i}", "a") for i in range(1, 4)])
        d = make_export(self.tmp, rows[:2])
        mpath = os.path.join(d, "manifest.json")
        m = json.load(open(mpath)); m["hash_chain"] = {"rows": 3, "last_row_hash": rows[2]["row_hash"]}
        json.dump(m, open(mpath, "w"))
        checks = dict(md.load_export(d)["checks"])
        self.assertIn("MISMATCH with manifest", checks["hash chain"])

    def test_withheld_notification_needs_review(self):
        rows = [row(1, "n", "notification", kind="auto_event", source="auto_event", detail=md.WITHHELD)]
        self.assertEqual(["notification details withheld while locked"],
                         [w for _, w in md.pending_review(md.current(rows))])
        rows.append(row(2, "l", "received_message", refers_to="n"))
        self.assertEqual([], md.pending_review(md.current(rows)))

    def test_system_rows_reach_the_scenario_sheet(self):
        rows = self.rows + [
            row(7, "v", "app_version_changed_since_last_seen", kind="system_event", source="system",
                detail="version 1 last seen, 2 now"),
            row(8, "w", "app_data_cleared", kind="system_event", source="system", detail="version 2 to 2"),
            row(9, "p", "profile_snapshot", kind="system_event", app_package=None, detail="profile id 2"),
            row(10, "x", "export", kind="export", app_package=None, detail="folder kdl_sc_phoneA_x"),
            row(11, "o", "app_version_changed_since_added", kind="system_event", source="system", detail="old name"),
        ]
        d = make_export(self.tmp, rows)
        out = os.path.join(self.tmp, "doc.xlsx")
        md.build([md.load_export(d)], out)
        listed = [str(v) for _, v in load_workbook(out)["Scenario"].iter_rows(values_only=True) if v]
        for action in ("app_version_changed_since_last_seen", "app_data_cleared", "profile_snapshot", "export",
                       "app_version_changed_since_added"):
            self.assertTrue(any(v.startswith(action + " ") or v.startswith(action + ":") for v in listed), action)

    def _run_main(self, rows, *extra):
        import contextlib
        import io
        tmp = tempfile.mkdtemp(dir=self.tmp)  # one export folder per call
        d = make_export(tmp, rows)
        buf = io.StringIO()
        with contextlib.redirect_stdout(buf):
            code = md.main([d, "-o", os.path.join(tmp, "doc.xlsx"), *extra])
        return code, buf.getvalue()

    def test_missing_noted_hash_warns_and_fails(self):
        rows = self._chained([row(i, f"e{i}", "a") for i in range(1, 4)])
        code, out = self._run_main(rows, "--expect-hash", rows[2]["row_hash"])
        self.assertEqual(0, code)
        self.assertNotIn("WARNING", out)
        # The noted row was cut off the end; the rest of the export is consistent.
        cut = rows[:2]
        code, out = self._run_main(cut, "--expect-hash", rows[2]["row_hash"])
        self.assertEqual(1, code)
        self.assertIn("MISSING", out)
        self.assertIn("WARNING", out)

    def test_broken_chain_exits_with_one(self):
        rows = self._chained([row(i, f"e{i}", "a", content=f"c{i}") for i in range(1, 4)])
        rows[1]["content"] = "changed"
        code, out = self._run_main(rows)
        self.assertEqual(1, code)
        self.assertIn("BROKEN at seq 2", out)

    def test_device_lines_follow_the_platform(self):
        d = make_export(self.tmp, self.rows)
        mpath = os.path.join(d, "manifest.json")
        out = os.path.join(self.tmp, "doc.xlsx")

        def scenario(profile):
            m = json.load(open(mpath)); m["profiles"] = [profile]
            json.dump(m, open(mpath, "w"))
            md.build([md.load_export(d)], out)
            return {r[0]: r[1] for r in load_workbook(out)["Scenario"].iter_rows(values_only=True) if r[0]}

        ios = scenario({"manufacturer": "Apple", "model": "iPhone14,5", "release": "26.6", "incremental": "23G71",
                        "kernel": "25.6.0", "sdk_int": None, "fingerprint": None})
        self.assertEqual("26.6, build 23G71", ios["iOS"])
        self.assertNotIn("Android", ios)
        self.assertNotIn("Fingerprint", ios)
        android = scenario({"manufacturer": "Google", "model": "Pixel 7a", "release": "17", "sdk_int": 37, "incremental": "1"})
        self.assertEqual("17 (SDK 37), build 1", android["Android"])
        self.assertNotIn("iOS", android)

    def test_sheet_names_are_valid_and_unique(self):
        used = set()
        self.assertEqual("a_b", md.sheet_name("a/b", used))
        self.assertEqual("a_b (2)", md.sheet_name("a:b", used))
        self.assertLessEqual(len(md.sheet_name("x" * 50, used)), 31)


if __name__ == "__main__":
    unittest.main()
