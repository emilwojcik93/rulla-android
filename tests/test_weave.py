#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Tests of weave.py: python3 test_weave.py"""
import importlib.util
import pathlib
import subprocess
import sys
import tempfile
import unittest

sys.dont_write_bytecode = True
here = pathlib.Path(__file__).resolve().parent
TOOL = next(p for p in (here / "weave.py", here.parent / "ci" / "weave.py") if p.is_file())
spec = importlib.util.spec_from_file_location("weave", TOOL)
weave = importlib.util.module_from_spec(spec)
spec.loader.exec_module(weave)

JAVA = '''class Game {
    /* void onStop() { } */
    void onStop() {
        if (asleep) return; // the phone
        String s = "}"; char c = '{';
        end(s, c);
    }

    void onResume() throws X {
        front = true;
    }

    int most(int a) { return Math.min(a, limit); }
}
'''
KOTLIN = '''class Car(val a: Int = 1) {
    private fun fits(f: Format): Boolean = !small || fitsSmall(f.width)

    fun text() = "${name("x}")} {"

    fun stop() {
        pause()
    }
}
'''
XML = '''<manifest>
    <!-- <service a="1" /> -->
    <application a="it's">
        <service a="1" />
    </application>
</manifest>
'''


class Edits(unittest.TestCase):
    def java(self, **e):
        return weave.edit(JAVA, "java", {k.rstrip("_"): v for k, v in e.items()})

    def test_put_keeps_what_the_name_held(self):
        s = self.java(in_="void onStop(", find="if ($WHEN) return;", put="if ($WHEN || car()) return;")
        self.assertIn("if (asleep || car()) return; // the phone", s)
        self.assertEqual(len(s), len(JAVA) + len(" || car()"))

    def test_spaces_lines_and_comments_do_not_count(self):
        other = JAVA.replace("if (asleep) return;", "if (  /* why */ asleep // x\n   )\n return ;")
        s = weave.edit(other, "java", {"in": "void onStop ( )", "find": "if ($W) return;", "put": "if ($W | c) return;"})
        self.assertIn("if (asleep | c) return;", s)

    def test_lines_beside(self):
        self.assertIn("        a();\n        b();\n        end(s, c);", self.java(find="end(s, c);", before="a();\nb();"))
        self.assertIn("return; // the phone\n        a();\n", self.java(find="if (asleep) return;", after="a();"))

    def test_start_and_end_of_a_block(self):
        self.assertIn("throws X {\n        a();\n        front = true;\n    }", self.java(in_="void onResume(", start="a();"))
        self.assertIn("front = true;\n        a();\n    }", self.java(in_="void onResume(", end="a();"))
        self.assertIn("int a) {\n        a();\n        return Math", self.java(in_="int most(", start="a();"))
        self.assertIn("limit); }\n    a();\n}", self.java(in_="class Game", end="a();"))

    def test_end_of_the_file(self):
        self.assertEqual(self.java(end="x"), JAVA + "x\n")

    def test_not_clear(self):
        for e in ({"find": "return", "put": ""}, {"find": "gone()", "put": ""}, {"in_": "void onPause(", "start": "a();"},
                  {"in_": "end(", "start": "a();"}):
            with self.assertRaises(weave.Misfit):
                self.java(**e)
        self.assertEqual(self.java(find="return", put="back", count="all").count("back"), 2)

    def test_mistakes(self):
        for e in ({"find": "return"}, {"put": "x"}, {"find": "$A", "put": ""}, {"find": "if ($A)", "put": "$B"},
                  {"find": "x", "put": "", "after": ""}):
            with self.assertRaises(weave.Mistake):
                self.java(**e)

    def test_a_dollar_of_the_code_stays(self):
        self.assertIn('front = true + "$x";', self.java(find="front = $V;", put='front = $V + "$x";'))

    def test_kotlin(self):
        s = weave.edit(KOTLIN, "kt", {"in": "fun fits(", "find": "!small || fitsSmall($W)", "put": "car() && (!small || fitsSmall($W))"})
        self.assertIn("Boolean = car() && (!small || fitsSmall(f.width))\n", s)
        self.assertIn("pause()\n        a()\n    }", weave.edit(KOTLIN, "kt", {"in": ["class Car", "fun stop("], "end": "a()"}))
        with self.assertRaises(weave.Misfit):  # the body after "=" ends before the next function
            weave.edit(KOTLIN, "kt", {"in": "fun fits(", "find": "pause()", "put": ""})

    def test_xml(self):
        s = weave.edit(XML, "xml", {"find": '<service a="1" />', "after": "<car />"})
        self.assertIn('        <service a="1" />\n        <car />\n    </application>', s)
        self.assertIn("    <car />\n    </application>", weave.edit(XML, "xml", {"find": "</application>", "before": "<car />"}))


class Traps(unittest.TestCase):
    '''Small made-up code for each trap.'''

    def put(self, code, kind="kt", **e):
        return weave.edit(code, kind, {k.rstrip("_"): v for k, v in e.items()})

    def misfit(self, code, kind="kt", **e):
        with self.assertRaises(weave.Misfit):
            self.put(code, kind, **e)

    def test_a_call_is_not_a_block(self):
        self.misfit("fun a() {\n    stop()\n    if (x) {\n    }\n}\n", in_="stop(", start="b()")
        self.misfit("import a.b.android.C\nclass D {\n}\n", "java", in_="android", start="b();")

    def test_a_function_without_a_body(self):
        self.misfit("interface I {\n    fun a(): Int\n    fun b() {\n    }\n}\n", in_="fun a(", start="x()")

    def test_a_header_that_ends_inside_its_block(self):
        s = self.put("fun a() {\n    run {\n        b()\n    }\n    if (x) {\n    }\n}\n", in_="run {", end="c()")
        self.assertIn("b()\n        c()\n    }", s)

    def test_start_goes_after_the_parameters_of_a_lambda(self):
        s = self.put("fun a() {\n    f { x, y ->\n        g()\n    }\n}\n", in_="f {", start="h()")
        self.assertIn("x, y ->\n        h()\n        g()", s)

    def test_start_of_a_java_constructor(self):
        s = self.put("class A {\n    A() {\n        super(1);\n        b();\n    }\n}\n", "java", in_="A(", start="c();")
        self.assertIn("super(1);\n        c();\n        b();", s)

    def test_lines_that_never_run(self):
        self.misfit("int a() {\n    b();\n    return c\n        + d;\n}\n", "java", in_="int a(", end="e();")
        self.misfit("fun a() {\n    b()\n    throw X()\n}\n", in_="fun a(", end="e()")
        self.misfit("int[] a() {\n    return new int[] {1};\n}\n", "java", in_="a(", end="e();")
        self.put("void a() {\n    if (x) return;\n}\n", "java", in_="void a(", end="e();")
        self.misfit("fun a(x: Int) {\n    when (x) {\n        1 -> b()\n    }\n}\n", in_="when (x)", start="e()")

    def test_no_braces(self):
        code = "void a() {\n    if (x)\n        b();\n    c();\n}\n"
        self.misfit(code, "java", find="b();", before="d();")
        self.misfit(code, "java", find="b();", after="d();")
        self.misfit(code, "java", find="if (x)", after="d();")
        self.misfit(code, "java", find="b();", put="")
        self.assertIn("e();\n    c();", self.put(code, "java", find="b();", put="e();"))

    def test_the_middle_of_a_statement(self):
        self.misfit("val a = list\n    .map()\n", find="list", after="b()")
        self.misfit("val a =\n    make()\n", find="make()", before="b()")

    def test_after_a_statement(self):
        self.assertEqual(self.put("a();", "java", find="a()", after="b();"), "a();\nb();")
        self.assertEqual(self.put("a(); /* x\n y */\n", "java", find="a();", after="b();"), "a();\nb(); /* x\n y */\n")

    def test_a_comment_before_the_last_brace(self):
        s = self.put("void a() {\n    b();\n    /* c\n    */ }\n", "java", in_="void a(", end="d();")
        self.assertIn("d();", [t.text + ("();") for t in weave.tokens(s, "java") if t.text == "d"])

    def test_words(self):
        self.assertIn("0..n", self.put("for (i in 0..size) {}\n", find="0..size", put="0..n"))
        self.misfit("if (a == 1) b\n", find="a = $V b", put="")
        self.assertEqual(self.put("f(\n    a,\n    b,\n)\n", find="f(a, b)", put="g()"), "g()\n")
        self.assertEqual(self.put("f(a)\n", find="f(a,)", put="g()"), "g()\n")
        self.assertEqual(len(weave.tokens('<a>12" <!-- x --> b</a>', "xml")), 10)
        self.assertEqual(len(weave.tokens("x = " + "'" * 3 + "a'b" + "'" * 3, "gradle")), 3)
        with self.assertRaises(weave.Misfit):
            weave.tokens("<a><!-- b</a>", "xml")

    def test_holes(self):
        for find in ("f($A)$B", "$A"):
            with self.assertRaises(weave.Mistake):
                self.put("f(1)\n", find=find, put="")
        self.misfit("f(f(1))\n", find="f($A)", put="g()")
        self.assertEqual(self.put("f(f(1))\n", find="f($A)", put="g($A)", count="all"), "g(f(1))\n")
        self.misfit("val a = 1\nval b = c.d()\n", find="val a = $V.d()", put="")
        self.misfit('<m><s n="1"/><s v="2" n="x"/></m>', "xml", find='<s $A v="2"', put="")

    def test_the_start_of_an_xml_file(self):
        s = self.put('<?xml version="1.0"?>\n<a/>\n', "xml", start="<!-- b -->")
        self.assertTrue(s.startswith('<?xml version="1.0"?>\n<!-- b -->\n<a/>'))


class Tool(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.dir = pathlib.Path(self.tmp.name)
        (self.dir / "hooks").mkdir()
        (self.dir / "src/app/main").mkdir(parents=True)
        self.game = self.dir / "src/app/main/Game.java"
        self.game.write_text(JAVA)

    def run_tool(self, *more, **hooks):
        for name, text in hooks.items():
            (self.dir / f"hooks/{name}.toml").write_text(text)
        return subprocess.run([sys.executable, TOOL, self.dir / "hooks", self.dir / "src", "--report", self.dir / "report", *more],
                              capture_output=True, text=True)

    GOOD = 'why = "x"\n[[edit]]\nfile = "app/main/Game.java"\nin = "void onStop("\nstart = "a();"\n'
    HALF = GOOD + '[[edit]]\nfile = "app/main/Game.java"\nfind = "gone();"\nput = ""\n'

    def test_all_or_nothing(self):
        r = self.run_tool(a=self.GOOD, b=self.HALF.replace("a();", "b();"))
        self.assertEqual(r.returncode, 4)
        self.assertEqual(self.game.read_text(), JAVA)

    def test_a_feature_that_may_be_missing(self):
        r = self.run_tool(a=self.GOOD, b='lose = "No b."\n' + self.HALF.replace("a();", "b();"))
        self.assertEqual(r.returncode, 0, r.stderr)
        self.assertIn("a();", self.game.read_text())
        self.assertNotIn("b();", self.game.read_text())
        self.assertIn("No b.", (self.dir / "report").read_text())

    def test_check_writes_nothing(self):
        self.assertEqual(self.run_tool("--check", a=self.GOOD).returncode, 0)
        self.assertEqual(self.game.read_text(), JAVA)

    def test_other_values(self):
        e = self.GOOD.replace("onStop", "onHalt") + '[[edit.or]]\nin = "void onResume("\n[[edit.or]]\nfind = "end($A);"\nafter = "a();"\n'
        self.assertEqual(self.run_tool(a=e).returncode, 0)
        self.assertIn("throws X {\n        a();", self.game.read_text())

    def test_a_place_that_may_be_gone(self):
        gone = self.HALF + 'gone = "Nothing to hide."\n' + self.GOOD.split("\n", 1)[1].replace("Game.", "Other.") + 'gone = "x"\n'
        r = self.run_tool(a=gone)
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
        self.assertIn("a();", self.game.read_text())
        self.assertIn("### a: note", (self.dir / "report").read_text())
        self.assertIn("Nothing to hide.", (self.dir / "report").read_text())
        twice = gone.replace("gone();", "return")  # there two times: not gone
        self.assertEqual(self.run_tool(a=twice).returncode, 4)

    def test_a_text_that_the_tool_cannot_read(self):
        self.game = self.game.rename(self.game.with_name("build.gradle"))
        self.game.write_text("def a = b =~ /[\"]/\n")
        r = self.run_tool(a='why = "x"\n[[edit]]\nfile = "app/main/build.gradle"\nend = "apply()"\n')
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
        self.assertTrue(self.game.read_text().endswith("\napply()\n"))

    def test_a_moved_file(self):
        (self.dir / "src/app/other").mkdir()
        self.game = self.game.rename(self.dir / "src/app/other/Game.java")
        self.assertEqual(self.run_tool(a=self.GOOD).returncode, 0)
        self.assertIn("a();", self.game.read_text())

    def test_crlf_stays(self):
        self.game.write_bytes(JAVA.replace("\n", "\r\n").encode())
        self.assertEqual(self.run_tool(a=self.GOOD).returncode, 0)
        self.assertEqual(self.game.read_bytes().count(b"\n"), self.game.read_bytes().count(b"\r\n"))

    def test_brackets_that_do_not_pair(self):
        r = self.run_tool(a=self.GOOD.replace("a();", "if (x) {"))
        self.assertEqual(r.returncode, 4)
        self.assertEqual(self.game.read_text(), JAVA)

    def test_another_file_with_the_same_name(self):
        (self.dir / "src/lib").mkdir()
        (self.dir / "src/lib/strings.xml").write_text("<a/>")
        r = self.run_tool(a='why = "x"\n[[edit]]\nfile = "app/res/values/strings.xml"\nend = "<b/>"\n')
        self.assertEqual(r.returncode, 4)
        self.assertIn("is it lib/strings.xml?", r.stdout)

    def test_the_report_names_lines(self):
        r = self.run_tool(a='why = "x"\n[[edit]]\nfile = "app/main/Game.java"\nfind = "return"\nput = ""\n')
        self.assertIn("(lines 4, 13)", r.stdout)

    def test_a_mistake(self):
        self.assertEqual(self.run_tool(a=self.GOOD + 'wher = "x"\n').returncode, 2)


if __name__ == "__main__":
    unittest.main()
