#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""The changes to Flow that work by a pattern, after the hooks: steps.py SOURCE [REPORT]

Pictures, addresses, the sign-in of Flow, the line that applies rulla.gradle, and the check of the launcher entry.
Appends to REPORT in the form of weave.py. Exit: 0 good, 4 something does not fit.

A step stops the build only if the app would have a second launcher entry or none, the sign-in of Flow, or a
picture with the logo of Flow. All else is a note: the report names it and the build goes on.
"""
import pathlib
import re
import sys
import xml.etree.ElementTree as ElementTree

HERE = pathlib.Path(__file__).resolve().parent.parent
RES = HERE / "overlay/app/src/auth/res"
ANDROID = "{http://schemas.android.com/apk/res/android}"
# The pictures of Flow by the pattern of their names, and our picture of the same kind. A new icon of Flow gets ours.
PICTURES = [
    (r"ic_flow_badge_glyph", "drawable/ic_flow_badge_glyph.xml"),
    (r"ic_flow_badge_.*", "drawable/ic_flow_badge_shape.xml"),
    (r"ic_(notification|flow)_logo.*", "drawable/ic_notification_logo.xml"),
    (r"(ic_splash_logo|splash_icon_).*", "drawable/ic_splash_logo.xml"),
    (r".*banner.*", "drawable-xhdpi/tv_banner.xml"),
    (r"(ic_launcher|ic_fg_).*", "drawable/ic_rulla_foreground.xml"),
]
# The start of the paths of the logo of Flow: a picture with one of these has a name that no pattern knows.
FLOW_PATHS = ("M21.58 7.16C21.33", "M10 7L18 7L17.2")
# The repository page and the issues page of Flow that a person opens become ours.
OURS = "https://github.com/emilwojcik93/rulla-android"
THEIRS = "https://github.com/Flow-Tube/Flow"
ADDRESS = re.compile('"' + re.escape(THEIRS) + r'(?:(/?)|/issues(?:/new(?:\?[^"$\s]*)?)?)(?=")')
# The one launcher entry that Flow switches on. rulla.xml names it.
ALIAS = ".IconFlowRed"

# (name, head of the report line, text); head None: does not fit
report = []


def bad(name, text):
    report.append((name, None, text))


def left_out(name, lose, text):
    report.append((name, "left out. " + lose, text))


def note(name, text):
    report.append((name, "note", text))


def pictures(source):
    count = 0
    for res in sorted(source.glob("app/src/*/res")):
        if res.parent.name not in ("main", "auth"):
            continue
        for path in sorted(res.glob("*/*")):
            kind, name = path.parent.name.split("-")[0], path.name.split(".")[0]
            if kind == "mipmap" and name.startswith("ic_launcher"):
                ours = "mipmap-anydpi-v26/ic_launcher.xml"
            elif kind == "drawable":
                ours = next((file for pattern, file in PICTURES if re.fullmatch(pattern, name)), None)
            else:
                ours = None
            if ours:
                text = (RES / ours).read_bytes()
                if path.suffix != ".xml":
                    path.unlink()
                    path = path.with_name(name + ".xml")
                path.write_bytes(text)
                count += 1
            elif path.suffix == ".xml" and any(p in path.read_text("utf-8") for p in FLOW_PATHS):
                bad("pictures", f"{path.relative_to(source)} draws the logo of Flow. Add its name to ci/steps.py.")
    if not count:
        note("pictures", "No picture of Flow has a name that ci/steps.py knows: check the icon of the app.")
    return count


def addresses(source):
    """By pattern, whatever the constant is called. Not the addresses that the app reads data from."""
    count = 0
    for path in sorted(source.glob("app/src/main/java/**/*.kt")):
        text = path.read_text("utf-8")
        if THEIRS not in text:
            continue
        new, n = text, 0
        # A file that makes links to numbered issues of Flow, as for its release notes, keeps them.
        if "/issues/$" not in text:
            new, n = ADDRESS.subn(lambda m: '"' + OURS + ("" if m[1] is not None else "/issues/new"), text)
        # A new issue goes to us in every form, also with a template or a value in the address.
        n += new.count(THEIRS + "/issues/new")
        new = new.replace(THEIRS + "/issues/new", OURS + "/issues/new")
        if re.search(re.escape(THEIRS) + r"/issues(?!/[$\d])", new):
            note("own-addresses", f"{path.relative_to(source)} still names the issues page of Flow.")
        if n:
            path.write_text(new, "utf-8")
            count += n
    if not count:
        note("own-addresses", "No link to the repository or the issues of Flow was found: check where problems go.")
    return count


def seams(source):
    """The interfaces for an account that Flow leaves open for a build with sign-in."""
    found = set()
    for path in source.glob("app/src/main/java/**/AccountSeamsModule.kt"):
        found |= set(re.findall(r"@BindsOptionalOf\s+abstract\s+fun\s+\w+\(\)\s*:\s*(\w+)", path.read_text("utf-8")))
    return found


def sign_in(source):
    """Takes the bindings out of the sign-in of Flow, whatever their number. AccountModule binds ours."""
    bind = re.compile(r"\n[ \t]*@Binds\s+abstract\s+fun\s+\w+\(\s*\w+\s*:\s*[\w.]+\s*,?\s*\)\s*:\s*([\w.]+)[ \t]*")
    open_places = seams(source)
    ours = set()
    for path in (HERE / "overlay").glob("app/src/main/java/net/rulla/**/AccountModule.kt"):
        ours |= set(re.findall(r"@Binds\s+abstract\s+fun\s+\w+\([^)]*\)\s*:\s*(\w+)", path.read_text("utf-8")))
    empty = set(re.findall(r"^\w+$", (HERE / "ci/auth.empty").read_text("utf-8"), re.M))
    modules = [p for p in sorted(source.glob("app/src/auth/java/**/*.kt")) if re.search(r"^@Module\b", p.read_text("utf-8"), re.M)]
    if not modules:
        if open_places:
            bad("sign-in", "Flow has places for an account and no module of the sign-in in app/src/auth: find where "
                "its sign-in binds them now.")
        else:
            note("sign-in", "Flow has no sign-in of its own here.")
        return
    theirs = []
    for module in modules:
        name, text = module.name, module.read_text("utf-8")
        ours_to_empty = name == "AuthModule.kt"

        def out(m):
            # AuthModule loses every binding, another module only the places for an account
            if not ours_to_empty and m[1] not in open_places:
                return m[0]
            theirs.append(m[1])
            return ""
        text = bind.sub(out, text)
        # comments do not count
        code = re.sub(r"/\*.*?\*/|//[^\n]*", "", text, flags=re.S)
        back = open_places & set(re.findall(r"@(?:Binds|Provides)\b[^{=]*?\)\s*:\s*([\w.]+)", code, re.S))
        if back:
            bad("sign-in", f"{name} still gives {', '.join(sorted(back))}: that would be the sign-in of Flow")
        elif ours_to_empty and re.search(r"@Binds\b", code):
            bad("sign-in", f"{name} has a binding in a form that ci/steps.py does not know")
        elif not ours_to_empty:
            note("sign-in", f"A new module of the sign-in of Flow: {name}")
        module.write_text(text, "utf-8")
    for name in sorted(set(theirs) - ours - empty):
        if name in open_places:
            left_out("sign-in-" + name, f"The account has nothing for the new place {name} of Flow.",
                     f"{name} is new. Bind it in AccountModule.kt, or add it to ci/auth.empty.")
        else:
            note("sign-in", f"{name} has no implementation now. If the app needs it, the build stops.")
    for name in sorted(ours - open_places):
        note("sign-in", f"AccountModule.kt binds {name}, which is not an open place of Flow")
    print(f"sign-in: {len(theirs)} bindings of Flow out, {len(ours)} of ours, empty: {', '.join(sorted(open_places - ours))}")


def manifest(source):
    path = source / "app/src/main/AndroidManifest.xml"
    application = ElementTree.parse(path).getroot().find("application")
    def starts(element):
        return any(c.get(ANDROID + "name") == "android.intent.category.LAUNCHER" for c in element.iter("category"))

    on = [a.get(ANDROID + "name") for a in application.findall("activity-alias")
          if starts(a) and a.get(ANDROID + "enabled") != "false"]
    launchers = [a.get(ANDROID + "name") for a in application.findall("activity") if starts(a)]
    entries = f"{', '.join(on + launchers) or 'nothing'}. See rulla.xml, ci/steps.py and the hook one-icon."
    if len(on + launchers) != 1:
        bad("launcher", f"the app must have one launcher entry, the manifest of Flow switches on: {entries}")
    elif on != [ALIAS]:
        note("launcher", f"The launcher entry is not the alias {ALIAS}, an installed app can lose its icon: {entries}")


def gradle(source):
    with (source / "app/build.gradle.kts").open("a", encoding="utf-8") as f:
        f.write('\napply(from = "rulla.gradle")\n')


def main():
    source = pathlib.Path(sys.argv[1])
    gradle(source)
    print(f"pictures: {pictures(source)} of Flow replaced")
    print(f"addresses: {addresses(source)} of Flow replaced")
    sign_in(source)
    manifest(source)
    text = "".join(f"### {name}: {head or 'does not fit'}\n\n~~~~~~\n{x}\n~~~~~~\n\n" for name, head, x in report)
    print(text, end="")
    if len(sys.argv) > 2:
        with open(sys.argv[2], "a", encoding="utf-8") as f:
            f.write(text)
    sys.exit(4 if any(head is None for _, head, _ in report) else 0)


if __name__ == "__main__":
    main()
