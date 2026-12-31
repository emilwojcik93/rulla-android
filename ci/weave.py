#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Puts our hooks into the source of another project.

    weave.py HOOKS SOURCE [--check] [--report FILE]

HOOKS is a folder of TOML files. A hook names its place by code: a function, and a statement in it. It has no line
numbers, and spaces, line breaks and comments do not count. So a new release of the project moves nothing for us.

One file is one feature: all its edits go in, or none.

    why = "The dark phone does not end a stream that is on the screen of the car."
    lose = "..."        only for a feature that the app can live without: what is missing then

    [[edit]]
    file = "app/src/main/java/com/example/Game.java"
    in = "void onStop("                  the function or class; a list goes from the outside to the inside
    find = "if ($WHEN) return;"          one place only. $NAME stands for any code between the words around it
    put = "if ($WHEN || Car.keeps(game)) return;"

In place of `put`: `before` or `after` adds lines beside what `find` names. Without `find`: `start` or `end` adds lines
at that end of the function, or of the file if there is no `in`.
`count = "all"` permits more than one place. `[[edit.or]]` holds other values to try if the first do not fit.
`gone = "..."` says why an edit is not needed if its place or file is not there. It is for an edit that takes something
of the project away or replaces it. The report has a note then: check that the thing is gone and not only written anew.

The tool refuses a place where the lines break the code: `end` after return or throw, `start` or `end` of a when or
switch, `before` or `after` at a body without braces or in the middle of a statement, brackets or tags that do not pair.

--check changes nothing. The report tells what does not fit, with the lines that look most like it.
Exit: 0 good (a feature with `lose` may be missing, see the report), 4 a feature that must be there does not fit,
2 a mistake in a hook.
"""
import argparse
import difflib
import pathlib
import re
import sys
import tomllib
import xml.etree.ElementTree

OPEN, CLOSE = "([{", ")]}"
WORD = re.compile(r"[^\W\d][\w$]*|\d\w*(?:\.\d\w*)*|`[^`\n]+`|\$\w+")
OPERATOR = re.compile(r"==|!=|<=|>=|&&|\|\||->|\?\.|\?:|::|!!|\+\+|--|[-+*/]=|\.\.")
NAME = re.compile(r"\$[A-Z][A-Z0-9_]*\b")
# A line that starts with one of these words is a new declaration of Kotlin: a body after "=" ends before it.
DECLARATION = set("""fun val var private internal public protected override class object companion inline suspend operator
abstract open const lateinit sealed data enum interface init typealias tailrec infix external @""".split())
# Between the parameters of a header and its "{": words that start more of the header, and words that can end a line in it.
MORE = set(": -> throws extends implements where by constructor private internal protected public @".split())
JOINS = MORE | set(", . < &".split())
# A statement does not start with one of these.
CONTINUES = set("; . ?. ?: : ? && || + - == != else catch finally".split())


class Misfit(Exception):
    """The place of a hook is not there, or not clear."""


class Gone(Misfit):
    """The place of a hook is not there at all."""


class Mistake(Exception):
    """A hook file is wrong."""


class Token:
    __slots__ = ("text", "start", "end", "first")

    def __init__(self, text, start, end, first):
        self.text, self.start, self.end, self.first = text, start, end, first  # first: the first of its line


def string_end(s, i, kind):
    """The index after the string that starts at i. A template ${...} of Kotlin or Groovy can hold strings."""
    begin, templates = i, kind in ("kt", "kts", "gradle") and s[i] == '"'
    quote = s[i] * 3 if s.startswith(s[i] * 3, i) else s[i]
    raw = len(quote) == 3
    i += len(quote)
    while i < len(s):
        if s[i] == "\\" and not (raw and kind in ("kt", "kts")):
            i += 2
        elif templates and s.startswith("${", i):
            depth, i = 1, i + 2
            while i < len(s) and depth:
                if s[i] in "\"'":
                    i = string_end(s, i, kind)
                    continue
                depth += (s[i] == "{") - (s[i] == "}")
                i += 1
        elif s.startswith(quote, i):
            i += len(quote)
            while raw and i < len(s) and s[i] == quote[0]:  # """a"""" ends with the last quote
                i += 1
            return i
        elif not raw and s[i] == "\n":
            break
        else:
            i += 1
    raise Misfit(f"a string without an end at line {s.count(chr(10), 0, begin) + 1}")


def tokens(s, kind):
    """The words of a source text without spaces and comments. kind: the extension of the file."""
    xml, out, i, first = kind == "xml", [], 0, True
    while i < len(s):
        c = s[i]
        if c.isspace():
            first |= c == "\n"
            i += 1
            continue
        end = 0
        if xml and s.startswith("<!--", i):
            end = s.find("-->", i) + 3
            if end < 3:
                raise Misfit("a comment without an end")
        elif not xml and s.startswith("//", i):
            end = s.find("\n", i)
            end = len(s) if end < 0 else end
        elif not xml and s.startswith("/*", i):
            end, depth = i + 2, 1
            while depth:
                a, b = s.find("*/", end), s.find("/*", end) if kind in ("kt", "kts") else -1
                if a < 0:
                    raise Misfit("a comment without an end")
                depth, end = (depth + 1, b + 2) if 0 <= b < a else (depth - 1, a + 2)
        if end:
            i = end
            continue
        word = WORD.match(s, i) or not xml and OPERATOR.match(s, i)
        if c in "\"'" and xml and out and out[-1].text == "=":  # in XML, only a value of an attribute is a string
            end = s.find(c, i + 1) + 1 or len(s)
        elif c in "\"'" and not xml:
            end = string_end(s, i, kind)
        else:
            end = word.end() if word else i + 1
        out.append(Token(s[i:end], i, end, first))
        i, first = end, False
    return out


def skip(ts, i):
    """The index after the token at i, or after its bracket pair. None: a bracket that closes something outside."""
    if ts[i].text in tuple(CLOSE):
        return None
    if ts[i].text not in tuple(OPEN):
        return i + 1
    depth = 0
    while i < len(ts):
        depth += (ts[i].text in tuple(OPEN)) - (ts[i].text in tuple(CLOSE))
        i += 1
        if not depth:
            return i
    return None


def match(pattern, ts, i, end, held, kind):
    """Matches the pattern at token i. Returns (index after it, {name: (from, to)}) or None.
    A comma before ")" or "]" does not count."""
    for n, p in enumerate(pattern):
        if not NAME.fullmatch(p):
            after = pattern[n + 1] if n + 1 < len(pattern) else ""
            if i + 1 < end and ts[i].text == "," and p != "," and ts[i + 1].text in (")", "]"):
                i += 1
            if i >= end or ts[i].text != p:
                if p == "," and after in (")", "]"):
                    continue
                return None
            i += 1
            continue
        stop = i
        # In a tag of XML, $NAME stays in the tag. In Kotlin, it does not go into the next declaration.
        tag = kind == "xml" and next((t.text for t in reversed(ts[:i]) if t.text in ("<", ">")), "") == "<"
        while stop < end and ts[stop].text != ";" and not (tag and ts[stop].text in ("<", ">")) \
                and not (kind in ("kt", "kts") and stop > i and ts[stop].first and ts[stop].text in ("val", "var", "fun")):
            stop = skip(ts, stop)
            if stop is None or stop > end:
                return None
            if p in held:
                a, b = held[p]
                if [t.text for t in ts[a:b]] != [t.text for t in ts[i:stop]]:
                    continue
            found = match(pattern[n + 1:], ts, stop, end, {**held, p: (i, stop)}, kind)
            if found:
                return found
        return None
    return i, held


def body_end(ts, j, b):
    """The end of a Kotlin body that starts after "=" at j."""
    k = j + 1
    while k < b and ts[k].text != ";" and not (k > j + 1 and ts[k].first and ts[k].text in DECLARATION):
        n = skip(ts, k)
        if n is None:
            break
        k = n
    return k


def block_of(header, ts, j, b):
    """The inside of the block of a header whose words end before j, or None: a call, or a declaration without a body."""
    opens = []
    for t in header:
        if t in tuple(OPEN):
            opens.append(t)
        elif t in tuple(CLOSE) and opens:
            opens.pop()
    if opens and opens[-1] == "{":  # the header ends inside its block
        depth, k = 1, j
        while k < b:
            depth += (ts[k].text == "{") - (ts[k].text == "}")
            if not depth:
                return j, k
            k += 1
        return None
    if header[-1] == "=":
        return j, body_end(ts, j - 1, b)
    depth, more = len(opens), False
    while j < b and depth > 0:  # a header may stop after "(": go to the end of the parameters
        depth += (ts[j].text in tuple(OPEN)) - (ts[j].text in tuple(CLOSE))
        j += 1
    while j < b and ts[j].text not in ("{", "=", ";", "}", ")", "]"):
        t = ts[j].text
        if ts[j].first and t not in JOINS and ts[j - 1].text not in JOINS:
            return None
        more = more or t in MORE
        if t == "<":
            angle = 0
            while j < b:
                angle += (ts[j].text == "<") - (ts[j].text == ">")
                j = skip(ts, j) or b
                if not angle:
                    break
        elif t == "(" or more:
            j = skip(ts, j) or b
        else:
            return None
    if j >= b or ts[j].text not in ("{", "="):
        return None
    if ts[j].text == "=":
        return j + 1, body_end(ts, j, b)
    return j + 1, (skip(ts, j) or b + 1) - 1


def scopes(header, ts, a, b, kind):
    """The insides of each block between a and b that starts with this header."""
    out = []
    for i in range(a, b):
        found = match(header, ts, i, b, {}, kind)
        if found:
            place = block_of(header, ts, found[0], b)
            if place and place not in out:
                out.append(place)
    return out


def opener(ts, i):
    """The word before the "(" of the ")" at i."""
    depth = 0
    while i > 0:
        depth += (ts[i].text == ")") - (ts[i].text == "(")
        if not depth:
            return ts[i - 1].text
        i -= 1
    return ""


def braceless(ts, i):
    """Is the code at i the body of an if, else or loop that has no braces?"""
    before = ts[i - 1].text if i > 0 else ""
    return before in ("else", "do") or before == ")" and opener(ts, i - 1) in ("if", "for", "while")


def leaves(ts, a, b, kind):
    """Does the block end with return or throw? Lines after that never run."""
    last, k = False, a
    while k < b:
        t, before = ts[k].text, ts[k - 1].text
        new = k == a or before in (";", "}") or kind != "java" and ts[k].first \
            and before not in ("->", "=", "?:", "&&", "||", "+") and not braceless(ts, k)
        if new and t not in CONTINUES:
            last = t in ("return", "throw")
        k = skip(ts, k) or b
    return last


def after_parameters(ts, a, b):
    """The start of a block: after "x, y ->" of a lambda."""
    k = a
    while k < b and not ts[k].first and ts[k].text not in DECLARATION:
        if ts[k].text == "->":
            return k + 1
        if ts[k].text == "(":
            k = skip(ts, k) or b
        elif WORD.fullmatch(ts[k].text) or ts[k].text in (",", ":", "<", ">", "?", ".", "*"):
            k += 1
        else:
            break
    return a


def indent_of(s, at):
    line = s.rfind("\n", 0, at) + 1
    return re.match(r"[ \t]*", s[line:]).group()


def lines(text, indent):
    """Our lines with the indent of the place. The indent between them stays."""
    rows = text.strip("\n").split("\n")
    own = min((len(r) - len(r.lstrip()) for r in rows if r.strip()), default=0)
    return "\n".join(indent + r[own:] if r.strip() else "" for r in rows)


def edit(s, kind, e):
    """The text s with one edit, or Misfit."""
    how = [k for k in ("put", "before", "after", "start", "end") if k in e]
    if len(how) != 1 or ("find" in e) != (how[0] in ("put", "before", "after")):
        raise Mistake("one of put, before, after with find, or one of start, end without it")
    how, text = how[0], e[how[0]]
    if "in" not in e and how == "end":
        return s.rstrip("\n") + "\n" + text.strip("\n") + "\n"
    if "in" not in e and how == "start":
        head = s.find("?>") + 2 if kind == "xml" and s.startswith("<?xml") else 0
        return s[:head] + ("\n" if head else "") + text.strip("\n") + "\n" + s[head:].lstrip("\n" if head else "")
    ts = tokens(s, kind)
    def number(i):
        return s.count("\n", 0, ts[i].start if i < len(ts) else len(s)) + 1

    def where(x):
        return ", ".join(str(number(i)) for i in x)

    places = [(0, len(ts))]
    headers = [e["in"]] if isinstance(e.get("in", []), str) else e.get("in", [])
    for header in headers:
        words = [t.text for t in tokens(header, kind)]
        if not words:
            raise Mistake("an empty in")
        places = list(dict.fromkeys(p for a, b in places for p in scopes(words, ts, a, b, kind)))
        if not places:
            raise Gone(f"no block starts with: {header}", header)
    if how in ("start", "end"):
        if len(places) != 1:
            raise Misfit(f"{len(places)} blocks start with: {e['in']} (they start at lines {where(a for a, b in places)})")
        a, b = places[0]
        if a == 0 or ts[a - 1].text not in ("{", "->"):
            raise Misfit(f"no braces after: {e['in']} (line {number(a)})")
        brace = a - 1
        if ts[brace].text == "{" and brace and (ts[brace - 1].text in ("when", "switch")
                                                or ts[brace - 1].text == ")" and opener(ts, brace - 1) in ("when", "switch")):
            raise Misfit(f"no lines at the {how} of a when or switch (line {number(brace)}): use find")
        if how == "start":
            if kind in ("kt", "kts", "gradle") and ts[brace].text == "{":
                a = after_parameters(ts, a, b)
            elif kind == "java" and a + 1 < b and ts[a].text in ("super", "this") and ts[a + 1].text == "(":
                a = skip(ts, a + 1) + 1  # a constructor must call super or this first
        elif leaves(ts, a, b, kind):
            raise Misfit(f"the block ends with return or throw (line {number(b)}), lines at its end never run: use find")
        close = ts[b].start  # the brace at the end
        if how == "start":
            opened = ts[a - 1].end
            here = a < b and ts[a].first
            deep = indent_of(s, ts[a].start) if here else indent_of(s, ts[a - 1].start) + "    "
            if here or a == b and ts[b].first:
                return s[:opened] + "\n" + lines(text, deep) + s[opened:]
            rest = indent_of(s, ts[a - 1].start) if a == b else deep
            return s[:opened] + "\n" + lines(text, deep) + "\n" + rest + s[opened:].lstrip()
        deep = indent_of(s, ts[a].start) if b > a and ts[a].first else indent_of(s, close) + "    "
        line = s.rfind("\n", 0, close) + 1
        if not s[line:close].strip():
            return s[:line] + lines(text, deep) + "\n" + s[line:]
        return s[:close].rstrip() + "\n" + lines(text, deep) + "\n" + indent_of(s, close) + s[close:]
    wanted = [t.text for t in tokens(e["find"], kind)]
    if not wanted or NAME.fullmatch(wanted[0]) or NAME.fullmatch(wanted[-1]):
        raise Mistake("find must start and end with a word of the code, not with $NAME")
    found = {}
    for a, b in places:
        for i in range(a, b):
            m = match(wanted, ts, i, b, {}, kind)
            if m:
                found.setdefault(i, m)
    every = e.get("count") == "all"
    if every:  # no two places over each other
        done = 0
        for i in sorted(found):
            if i < done:
                del found[i]
            else:
                done = found[i][0]
    if not found:
        inside = f" (searched: lines {', '.join(f'{number(a)}-{number(b)}' for a, b in places)})" if headers else ""
        raise Gone(f"not there: {e['find'].strip()}{inside}")
    if len(found) > 1 and not every:
        raise Misfit(f"{len(found)} times there: {e['find'].strip()} (lines {where(sorted(found))})")
    code = kind in ("java", "kt", "kts", "gradle")
    for i, (j, held) in sorted(found.items(), reverse=True):
        a, b = ts[i].start, ts[j - 1].end

        def value(m):
            if m[0] not in held:
                raise Mistake(f"{m[0]} is not in find")
            x, y = held[m[0]]
            return s[ts[x].start:ts[y - 1].end] if y > x else ""
        new = NAME.sub(value, text)
        if code:
            joined = not new.lstrip().startswith(".")
            before = ts[i - 1].text if i else ""
            bad = braceless(ts, i) and (how != "put" or not new.strip())
            bad = bad or how == "before" and joined and (before in (".", "?.", "::", "=") or before == "->" and not ts[i].first)
            bad = bad or how == "after" and (ts[j - 1].text != "{" and braceless(ts, j)
                                             or joined and j < len(ts) and ts[j].text in (".", "?.", "?:"))
            if bad:
                raise Misfit(f"line {number(i)}: lines {how} this place break the code around it"
                             " (no braces, or in the middle of a statement): use put with the whole statement")
        if how == "put":
            s = s[:a] + new.strip("\n") + s[b:]
        elif how == "before":
            pad = indent_of(s, a)
            s = s[:a] + lines(new, pad).lstrip() + "\n" + pad + s[a:]
        else:
            k = j
            if code and k < len(ts) and ts[k].text == ";" and "\n" not in s[b:ts[k].start]:
                b, k = ts[k].end, k + 1  # the ";" stays with its statement
            stop = s.find("\n", b)
            stop = len(s) if stop < 0 else stop
            rest = s[b:stop]
            begin, finish = ("<!--", "-->") if kind == "xml" else ("/*", "*/")
            if k < len(ts) and ts[k].start < stop or begin in rest and finish not in rest[rest.rfind(begin):]:
                stop = b  # more code on this line, or a comment that goes on
            s = s[:stop] + "\n" + lines(new, indent_of(s, a)) + s[stop:]
    return s


def hint(s, e, header=None):
    """The lines of the text that look most like the place of the hook."""
    want = header or e.get("find") or (e["in"] if isinstance(e.get("in", ""), str) else e["in"][-1])
    want = " ".join(max(NAME.sub("", want).strip().split("\n"), key=len).split())
    rows = [(difflib.SequenceMatcher(None, want, r.strip()).ratio(), n, r) for n, r in enumerate(s.split("\n"), 1) if r.strip()]
    best = sorted(sorted(rows, reverse=True)[:3], key=lambda r: r[1])
    return "\n".join(f"    line {n}: {r.strip()[:160]}" for ratio, n, r in best if ratio > 0.4)


def find_file(source, name):
    """The file, or the only one with the same name if the project moved it."""
    if (source / name).is_file():
        return source / name
    want = pathlib.PurePath(name)
    tests = {"test", "androidTest"}
    same = []
    for p in source.rglob(want.name):
        parts = p.relative_to(source).parts
        made = parts[:parts.index("src")] if "src" in parts else parts
        if p.is_file() and ".git" not in parts and "build" not in made and tests & set(parts) == tests & set(want.parts):
            same.append(p)
    # Many files have the name strings.xml or build.gradle: such a file must be in a folder with the same name.
    common = want.suffix in (".xml", ".gradle", ".kts", ".properties")
    fit = [p for p in same if not common or p.parent.name == want.parent.name]
    if len(fit) == 1:
        return fit[0]
    same += [p for p in source.rglob(want.stem + ".*") if p.suffix in (".java", ".kt") and want.suffix in (".java", ".kt")
             and p not in same]
    raise Gone(f"no file {name}" + "".join(f"\n    is it {p.relative_to(source).as_posix()}?" for p in sorted(same)[:5]))


def whole(s, kind):
    """Is the text well formed: XML parses, or the brackets of the code pair?"""
    if kind == "xml":
        try:
            xml.etree.ElementTree.fromstring(s.encode())
        except xml.etree.ElementTree.ParseError:
            return False
        return True
    if kind not in ("java", "kt", "kts", "gradle"):
        return True
    opens = []
    for t in tokens(s, kind):
        if t.text in tuple(OPEN):
            opens.append(CLOSE[OPEN.index(t.text)])
        elif t.text in tuple(CLOSE) and (not opens or opens.pop() != t.text):
            return False
    return not opens


def feature(path, source, texts):
    """(the texts after all edits of one hook file, how many edits, notes). Raises Misfit with every edit that does not fit."""
    try:
        hook = tomllib.loads(path.read_text("utf-8"))
        unknown = set(hook) - {"why", "lose", "edit"}
        if unknown or not hook.get("why") or not isinstance(hook.get("edit"), list) or not hook["edit"]:
            raise Mistake(f"needs why and [[edit]]; not known: {sorted(unknown)}")
        for e in hook["edit"]:
            for one in [e, *e.get("or", [])]:
                unknown = set(one) - {"file", "in", "find", "put", "before", "after", "start", "end", "count", "or", "gone"}
                if unknown:
                    raise Mistake(f"not known: {sorted(unknown)}")
                if one.get("count", "all") != "all":
                    raise Mistake('count can only be "all"')
                for key in ("file", "find", "put", "before", "after", "start", "end", "gone"):
                    if not isinstance(one.get(key, ""), str):
                        raise Mistake(f"{key} must be a text")
    except (tomllib.TOMLDecodeError, Mistake) as x:
        raise Mistake(f"{path.name}: {x}") from None
    new, bad, notes = dict(texts), [], []
    for n, e in enumerate(hook["edit"], 1):
        misfits, gone = [], "gone" in e
        places = {"in", "find", "put", "before", "after", "start", "end"}
        for other in [None, *e.get("or", [])]:
            one = {k: v for k, v in e.items() if k != "or"}
            if other:
                if set(other) & {"put", "before", "after", "start", "end"}:
                    one = {k: v for k, v in one.items() if k not in places - {"in", "find"}}
                if set(other) & {"start", "end"}:
                    one.pop("find", None)
                one |= other
            s = None
            try:
                if "file" not in one:
                    raise Mistake("no file")
                file = find_file(source, one["file"])
                s = new[file] if file in new else file.read_text("utf-8")
                new[file] = edit(s, file.suffix[1:], one)
                break
            except Mistake as x:
                raise Mistake(f"{path.name}, edit {n}: {x}") from None
            except Misfit as x:
                gone = gone and isinstance(x, Gone)
                header = x.args[1] if len(x.args) > 1 else None
                misfits.append(f"edit {n}, {one['file']}: {x.args[0]}" + (f"\n{hint(s, one, header)}" if s else ""))
        else:
            if gone:
                notes += misfits + [e["gone"]]
            else:
                bad += misfits
    for file, s in new.items():
        old = texts[file] if file in texts else file.read_text("utf-8")
        try:
            if s == old or not whole(old, file.suffix[1:]):
                continue
        except Misfit:  # a text that the tool cannot read, for example with "/" as a quote: nothing to compare
            continue
        try:
            good = whole(s, file.suffix[1:])
        except Misfit:
            good = False
        if not good:
            bad.append(f"{file.name}: the brackets or tags do not pair after the edits")
    if bad:
        raise Misfit("\n".join(bad))
    return new, len(hook["edit"]), "\n".join(notes)


def main():
    a = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    a.add_argument("hooks", type=pathlib.Path)
    a.add_argument("source", type=pathlib.Path)
    a.add_argument("--check", action="store_true")
    a.add_argument("--report", type=pathlib.Path)
    a = a.parse_args()
    paths = sorted(a.hooks.glob("*.toml"))
    if not paths or not a.source.is_dir():
        sys.exit("no hooks or no source")
    texts, count, lost, broken, notes = {}, 0, [], [], []
    for path in paths:
        try:
            texts, n, note = feature(path, a.source, texts)
            count += n
            if note:
                notes.append((path.stem, note))
        except Mistake as x:
            print(x, file=sys.stderr)
            sys.exit(2)
        except Misfit as x:
            lose = tomllib.loads(path.read_text("utf-8")).get("lose")
            (lost if lose else broken).append((path.stem, lose, str(x)))
    if not a.check and not broken:
        for file, s in texts.items():
            file.write_text(s, "utf-8", newline="\r\n" if b"\r\n" in file.read_bytes() else "\n")
    print(f"{len(paths) - len(lost) - len(broken)} of {len(paths)} features fit: {count} edits in {len(texts)} files")
    heads = [(f"{name}: does not fit", x) for name, _, x in broken] + [(f"{name}: left out. {lose}", x) for name, lose, x in lost]
    heads += [(f"{name}: note", x) for name, x in notes]
    report = "".join(f"### {head}\n\n~~~~~~\n{x}\n~~~~~~\n\n" for head, x in heads)
    print(report, end="")
    if a.report:
        a.report.write_text(report, "utf-8")
    sys.exit(4 if broken else 0)


if __name__ == "__main__":
    main()
