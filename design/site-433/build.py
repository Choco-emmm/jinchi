"""Assemble the offline homepage from the standalone previews."""
from pathlib import Path
from string import Template
from textwrap import indent
import re

ROOT = Path(__file__).resolve().parent


def render():
    includes, sections = [], []
    for name in ("trial", "group", "pantry", "journal", "privacy", "download"):
        includes.append(f'<link rel="stylesheet" href="{name}/style.css">')
        if name == "privacy":
            section = (ROOT / name / "section.html").read_text(encoding="utf8")
        else:
            includes.append(f'<script defer src="{name}/main.js"></script>')
            page = (ROOT / name / "index.html").read_text(encoding="utf8")
            section = page[page.index("<section "):page.rindex("</section>") + len("</section>")]
            section = section.replace('href="../index.html"', 'href="#intro"')
            section = section.replace('href="../', 'href="')
            section = re.sub(r'<img ([^>]*?)src="', rf'<img \1src="{name}/', section)
            if name == "download":
                section = section.replace("<img ", '<img loading="lazy" ')
        sections.append(indent(section.strip(), "    "))
    template = Template((ROOT / "cover.template.html").read_text(encoding="utf8"))
    return template.substitute(includes=indent("\n".join(includes), "  "), sections="\n".join(sections))


if __name__ == "__main__":
    (ROOT / "index.html").write_text(render(), encoding="utf8")
