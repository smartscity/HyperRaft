"""Draw measured intervals over resource roles without inventing causal attribution."""
from html import escape
from pathlib import Path


COLORS = {'NET': '#2779bd', 'DISK': '#bd7618', 'HEAP': '#268253',
          'CPU': '#087e88', 'QUEUE': '#607286', 'TAIL': '#9945a8'}


def render_resource_svg(path, pairs, *, rejected=False):
    """Render existing distributions; resource tags are roles, not exclusive costs."""
    width, height = 1800, 1900
    parts = [f'<svg xmlns="http://www.w3.org/2000/svg" width="{width}" height="{height}" '
             f'viewBox="0 0 {width} {height}">',
             '<defs><marker id="arrow" viewBox="0 0 10 10" refX="9" refY="5" '
             'markerWidth="7" markerHeight="7" orient="auto-start-reverse">'
             '<path d="M0 0 L10 5 L0 10Z" fill="#8293a6"/></marker></defs>',
             '<rect width="1800" height="1900" fill="#f5f7fb"/>',
             '<style>text{font-family:Arial,sans-serif;fill:#172b4d}</style>']

    def text(x, y, value, size=18, color='#172b4d', bold=False):
        parts.append(f'<text x="{x}" y="{y}" font-size="{size}" '
                     f'style="fill:{color}" font-weight="{700 if bold else 400}">{escape(value)}</text>')

    def box(x, y, w, h, fill='white', stroke='#cbd5e1', radius=12):
        parts.append(f'<rect x="{x}" y="{y}" width="{w}" height="{h}" rx="{radius}" '
                     f'fill="{fill}" stroke="{stroke}"/>')

    def line(x1, y1, x2, y2, *, arrow=False, dash=False, color='#8293a6'):
        arrow_attribute = ' marker-end="url(#arrow)"' if arrow else ''
        dash_attribute = ' stroke-dasharray="5 6"' if dash else ''
        parts.append(f'<path d="M{x1} {y1} L{x2} {y2}" fill="none" stroke="{color}" '
                     f'stroke-width="2"{arrow_attribute}{dash_attribute}/>')

    def icon(x, y, role):
        c = COLORS[role]
        parts.append(f'<g transform="translate({x} {y})" fill="none" stroke="{c}" stroke-width="2">')
        if role == 'DISK':
            parts.append('<path d="M0 5 V24 C0 31 28 31 28 24 V5"/><ellipse cx="14" cy="5" rx="14" ry="5"/>')
        elif role == 'NET':
            parts.append('<circle cx="4" cy="15" r="4"/><circle cx="25" cy="4" r="4"/>'
                         '<circle cx="25" cy="26" r="4"/><path d="M8 13 L21 6 M8 17 L21 24"/>')
        elif role == 'HEAP':
            parts.append('<rect x="0" y="5" width="30" height="20" rx="2"/>'
                         '<path d="M5 10 V20 M12 10 V20 M19 10 V20 M26 10 V20 M5 25 V30 M15 25 V30 M25 25 V30"/>')
        elif role == 'CPU':
            parts.append('<rect x="5" y="5" width="20" height="20" rx="2"/>'
                         '<path d="M10 0 V5 M20 0 V5 M10 25 V30 M20 25 V30 M0 10 H5 M0 20 H5 M25 10 H30 M25 20 H30"/>')
        elif role == 'QUEUE':
            parts.append('<rect x="0" y="2" width="28" height="7" rx="2"/>'
                         '<rect x="0" y="12" width="28" height="7" rx="2"/>'
                         '<rect x="0" y="22" width="28" height="7" rx="2"/>')
        else:
            parts.append('<path d="M0 24 H8 L13 3 L18 24 H30"/>')
        parts.append('</g>')

    def tags(x, y, roles):
        for role in roles:
            box(x, y, 70, 22, '#f7f9fc', COLORS[role], 5)
            text(x + 7, y + 16, role, 13, COLORS[role], True)
            x += 79

    def stats(x, y, value, small=False):
        if 'meanMs' not in value:
            text(x, y, 'N/A — no separate commit-index file', 15, '#607286')
            return
        text(x, y, f'mean {value["meanMs"]:.3f} ms', 21 if small else 25, bold=True)
        text(x, y + 25, f'P50 {value["p50Ms"]:.3f} ms', 15 if small else 17)
        text(x + (170 if small else 215), y + 25,
             f'P99 {value["p99Ms"]:.3f} ms', 15 if small else 17, COLORS['TAIL'], True)

    # A single scale for comparable main-path mean bars; no fabricated time series.
    scale = max(v['stages'][k]['meanMs'] for v in pairs.values()
                for k in ('admission', 'commit_ready', 'apply_dispatch', 'delivery'))

    def bar(x, y, value):
        box(x, y, 805, 8, '#edf1f6', '#edf1f6', 3)
        box(x, y, max(1, 805 * value['meanMs'] / scale), 8, '#334d68', '#334d68', 3)

    text(35, 46, 'Ordinary writes — follow the request through the machine', 32, bold=True)
    text(35, 78, 'LEFT HyperRaft  |  RIGHT JRaft  ·  elapsed milliseconds  ·  same host / 3 replicas / client RPC excluded', 18)
    if rejected:
        box(30, 96, 1740, 55, '#fff0f0', '#b42318')
        text(47, 130, 'REJECTED COMPARISON: native signal dumps interfered. Values are observations, not a performance ranking.',
             21, '#b42318', True)
    else:
        text(35, 130, 'Instrumented diagnostic only. Resource involvement is shown; exclusive resource costs are not measured.', 20)
    for x, role, label in [(35, 'NET', 'Network'), (300, 'DISK', 'Disk / sync'),
                           (580, 'HEAP', 'Heap / copying'), (880, 'CPU', 'CPU work'),
                           (1150, 'QUEUE', 'Queue / scheduling'), (1490, 'TAIL', 'Tail / jitter')]:
        icon(x, 171, role)
        text(x + 43, 194, label, 20, COLORS[role], True)
    text(35, 226, 'Colors identify resources. Dark bars compare means on one scale. Purple P99 is an observed tail, not a proven GC cause.', 17)

    for x, engine in [(30, 'HYPERRAFT'), (915, 'JRAFT')]:
        p = pairs[engine]
        s = p['stages']
        box(x, 250, 855, 100, '#e8eff8', '#a9bdd6')
        text(x + 20, 280, engine + ' — WHOLE REQUEST', 25, bold=True)
        stats(x + 20, 313, p['total'])
        text(x + 560, 315, f'{p["count"]:,} complete requests', 17)

        box(x, 380, 855, 132)
        icon(x + 20, 396, 'QUEUE')
        text(x + 65, 419, '1  Ingress / admission and native batching', 22, bold=True)
        tags(x + 590, 398, ('QUEUE', 'CPU', 'HEAP'))
        stats(x + 20, 454, s['admission'])
        bar(x + 20, 493, s['admission'])
        line(x + 427, 513, x + 427, 540, arrow=True)

        box(x, 540, 855, 417, '#f9fbfe', '#a9bdd6')
        text(x + 20, 573, '2  Consensus — accepted to native commit dispatch', 22, bold=True)
        stats(x + 20, 609, s['commit_ready'])
        bar(x + 20, 650, s['commit_ready'])
        line(x + 427, 672, x + 210, 694, arrow=True)
        line(x + 427, 672, x + 644, 694, arrow=True)

        box(x + 15, 700, 405, 199, '#fffaf1', '#dcbe8f')
        icon(x + 30, 714, 'DISK')
        text(x + 75, 738, 'Leader log storage', 21, COLORS['DISK'], True)
        text(x + 30, 766, 'Setup / storage queue', 16)
        stats(x + 30, 790, s['storage_queue'], True)
        text(x + 30, 846, 'Synchronous log append', 16, COLORS['DISK'], True)
        text(x + 30, 872, f'mean {s["storage_io"]["meanMs"]:.3f} ms  |  P50 {s["storage_io"]["p50Ms"]:.3f}', 16)
        text(x + 30, 892, f'P99 {s["storage_io"]["p99Ms"]:.3f} ms · includes software / locks', 15, COLORS['TAIL'])

        box(x + 435, 700, 405, 199, '#f2f8fe', '#9cbfe0')
        icon(x + 450, 714, 'NET')
        text(x + 495, 738, 'Replication / first ACK', 21, COLORS['NET'], True)
        text(x + 450, 767, 'Leader → loopback → Follower → ACK', 17)
        stats(x + 450, 799, s['replication'], True)
        tags(x + 450, 844, ('NET', 'DISK', 'QUEUE', 'CPU'))
        text(x + 450, 888, 'Follower disk and pure wire time: not isolated', 15)
        line(x + 210, 905, x + 427, 923, arrow=True)
        line(x + 644, 905, x + 427, 923, arrow=True)
        text(x + 130, 947, 'Overlapping branches / native commit checks — do not sum', 17)
        line(x + 427, 958, x + 427, 985, arrow=True)

        box(x, 985, 855, 245)
        icon(x + 20, 1001, 'QUEUE')
        text(x + 65, 1024, '3  Commit dispatch → business Apply starts', 22, bold=True)
        tags(x + 590, 1003, ('QUEUE', 'DISK', 'CPU'))
        stats(x + 20, 1060, s['apply_dispatch'])
        bar(x + 20, 1100, s['apply_dispatch'])
        text(x + 20, 1135, 'Commit storage queue', 16)
        text(x + 440, 1135, 'Commit metadata persistence', 16, COLORS['DISK'])
        stats(x + 20, 1160, s['commit_queue'], True)
        stats(x + 440, 1160, s['commit_io'], True)
        text(x + 20, 1212, f'Accepted → Apply (2 + 3): mean {s["consensus_apply"]["meanMs"]:.3f}'
             f' / P50 {s["consensus_apply"]["p50Ms"]:.3f} / P99 {s["consensus_apply"]["p99Ms"]:.3f} ms', 16)
        line(x + 427, 1231, x + 427, 1258, arrow=True)

        box(x, 1260, 855, 158)
        icon(x + 20, 1278, 'CPU')
        text(x + 65, 1302, '4a  Business computation', 21, COLORS['CPU'], True)
        stats(x + 20, 1341, s['compute'], True)
        text(x + 20, 1394, 'CPU + objects; wall time includes stalls', 16)
        line(x + 405, 1320, x + 440, 1320, arrow=True)
        icon(x + 445, 1278, 'HEAP')
        text(x + 490, 1302, '4b  Install immutable state', 21, COLORS['HEAP'], True)
        stats(x + 445, 1341, s['install'], True)
        text(x + 445, 1394, 'Heap allocation / history copy + CPU', 16)
        line(x + 427, 1419, x + 427, 1446, arrow=True)

        box(x, 1448, 855, 132)
        icon(x + 20, 1464, 'QUEUE')
        text(x + 65, 1487, '5  Applied result → driver observes completion', 22, bold=True)
        tags(x + 670, 1466, ('QUEUE', 'CPU'))
        stats(x + 20, 1522, s['delivery'])
        bar(x + 20, 1560, s['delivery'])
        # Dashed side rails indicate an influence, not a serial duration.
        rail = x + 850
        line(rail, 365, rail, 1595, dash=True, color=COLORS['TAIL'])
        for y in (380, 540, 985, 1260, 1448):
            line(rail - 8, y, rail, y, color=COLORS['TAIL'])

    box(30, 1610, 1740, 245, '#f9f1fb', '#bd90c7')
    icon(50, 1630, 'TAIL')
    text(95, 1654, 'JVM / OS jitter can stretch multiple stages — it is not another additive step', 26, COLORS['TAIL'], True)
    text(55, 1694, 'OBSERVED: P50 / P99 distributions above. A large P99 locates a tail; it does not identify the cause.', 21)
    text(55, 1732, 'POSSIBLE INFLUENCES: GC / safepoints, runnable-thread delays, lock contention, I/O stalls and recording overhead.', 20)
    text(55, 1769, 'ATTRIBUTION NOT MEASURED: no per-request proof of which pause caused which spike; no network / disk / RAM pie-chart split.', 19)
    if rejected:
        text(55, 1806, 'CONFIRMED INTERFERENCE: JRaft signal-handler dump writes during both recordings. Corrected timed replacement: NOT_RUN.',
             19, '#b42318', True)
    else:
        text(55, 1806, 'INTERFERENCE GATE: asynchronous samples, signal-handler events and native dump files must be absent.', 19)
    text(55, 1838, 'Schematic resource paths, not a packet trace. CPU/heap labels describe work; storage spans are method elapsed time, not pure device service time.', 16)
    text(35, 1886, 'Main path means (1 + 2 + 3 + 4a + 4b + 5) add to total. Nested intervals and P50/P99 never add. N/A is not zero.', 18)
    parts.append('</svg>')
    Path(path).write_text('\n'.join(parts))


if __name__ == '__main__':
    import argparse
    import json
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--summary', required=True)
    parser.add_argument('--output', required=True)
    parser.add_argument('--rejected', action='store_true')
    args = parser.parse_args()
    render_resource_svg(args.output, json.loads(Path(args.summary).read_text())['pooled'],
                        rejected=args.rejected)
