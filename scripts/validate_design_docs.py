#!/usr/bin/env python3
"""Check repository Markdown links and extract every Mermaid block for rendering.

Usage: python3 scripts/validate_design_docs.py --output /tmp/hyperraft-docs
Rendered results are produced separately by render_design_mermaid.cjs with an
explicit local Mermaid bundle and Playwright installation. No network is used.
"""
import argparse
import json
import re
import subprocess
from pathlib import Path
from urllib.parse import unquote, urlsplit

FENCE = re.compile(r'^\s*(`{3,}|~{3,})([^\n]*)\n', re.M)
LINK = re.compile(r'(?<!!)\[[^\]\n]*\]\((<[^>\n]+>|[^\n]*?)\)|!\[[^\]\n]*\]\((<[^>\n]+>|[^\n]*?)\)')


def split_blocks(text):
    """Return prose with code blanked out and fenced Mermaid source positions."""
    lines = text.splitlines(keepends=True)
    prose, diagrams = [], []
    fence, language, body, start = None, None, [], 0
    for line_no, line in enumerate(lines, 1):
        match = re.match(r'^\s*(`{3,}|~{3,})(.*)$', line)
        if fence is None and match:
            fence, language = match.group(1), match.group(2).strip()
            start, body = line_no, []
            prose.append('\n')
        elif fence and re.match(r'^\s*' + re.escape(fence[0]) + '{' + str(len(fence)) + r',}\s*$', line):
            if language == 'mermaid':
                diagrams.append((start, ''.join(body)))
            fence = None
            prose.append('\n')
        elif fence:
            body.append(line)
            prose.append('\n')
        else:
            prose.append(line)
    if fence:
        raise ValueError(f'unclosed code fence at line {start}')
    return ''.join(prose), diagrams


def anchors(prose):
    result = set(re.findall(r'<a\s+(?:name|id)=[\"\']([^\"\']+)', prose))
    used = {}
    for match in re.finditer(r'^ {0,3}#{1,6}\s+(.+?)\s*#*\s*$', prose, re.M):
        heading = re.sub(r'<[^>]+>', '', match.group(1)).lower()
        heading = re.sub(r'[^\w\-\s]', '', heading).replace(' ', '-')
        count = used.get(heading, 0)
        used[heading] = count + 1
        result.add(heading if count == 0 else f'{heading}-{count}')
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    root = Path(__file__).resolve().parents[1]
    paths = subprocess.check_output(['git', 'ls-files', '--cached', '--others', '--exclude-standard', '-z'], cwd=root).decode().split('\0')
    paths = sorted({p for p in paths if p.endswith('.md') and (root / p).is_file()})
    args.output.mkdir(parents=True, exist_ok=True)
    contents, errors, diagrams = {}, [], []
    for path in paths:
        try:
            prose, blocks = split_blocks((root / path).read_text())
            contents[path] = (prose, anchors(prose))
            for line, source in blocks:
                diagrams.append({'file': path, 'line': line, 'source': source})
        except ValueError as error:
            errors.append({'file': path, 'error': str(error)})
    checked = 0
    for path, (prose, _) in contents.items():
        targets = [(m.start(), m.group(1) or m.group(2)) for m in LINK.finditer(prose)]
        targets += [(m.start(), m.group(1)) for m in re.finditer(r'^\s*\[[^\]]+\]:\s*(\S+)', prose, re.M)]
        targets += [(m.start(), m.group(1)) for m in re.finditer(r'<(?:a|img)\b[^>]*?(?:href|src)=[\"\']([^\"\']+)', prose)]
        for offset, raw in targets:
            target = raw.strip()
            if target.startswith('<') and target.endswith('>'):
                target = target[1:-1]
            else:
                target = re.sub(r'\s+[\"\'].*$', '', target)
            parsed = urlsplit(target)
            if parsed.scheme or parsed.netloc or not target:
                continue
            checked += 1
            resolved = (root / path).parent / unquote(parsed.path) if parsed.path else root / path
            resolved = resolved.resolve()
            error = None
            if not resolved.exists():
                error = 'missing target'
            elif parsed.fragment and resolved.suffix == '.md':
                relative = str(resolved.relative_to(root)) if resolved.is_relative_to(root) else None
                dest = contents.get(relative)
                if dest is None:
                    dest = (None, anchors(split_blocks(resolved.read_text())[0]))
                if unquote(parsed.fragment) not in dest[1]:
                    error = 'missing heading anchor'
            if error:
                errors.append({'file': path, 'line': prose.count('\n', 0, offset) + 1, 'target': target, 'error': error})
    report = {'markdown_files': len(paths), 'local_links_checked': checked, 'mermaid_blocks': len(diagrams), 'errors': errors}
    (args.output / 'links.json').write_text(json.dumps(report, ensure_ascii=False, indent=2)+'\n')
    (args.output / 'mermaid-input.json').write_text(json.dumps(diagrams, ensure_ascii=False, indent=2)+'\n')
    print(json.dumps(report, ensure_ascii=False, indent=2))
    raise SystemExit(bool(errors))


if __name__ == '__main__':
    main()
