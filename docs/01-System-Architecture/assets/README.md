# Architecture diagram assets

## Group DR topology

The Hong Kong / Singapore example belongs to
[Multi-AZ and DR architecture](../10-Multi-AZ-And-DR.md). It illustrates the
independent-cluster design currently under review; it does not define new
runtime capabilities, a deployment configuration, or a failover protocol.

| File | Purpose |
| --- | --- |
| [group-dr-topology.html](group-dr-topology.html) | Self-contained interactive document; open in a browser. |
| [group-dr-topology.svg](group-dr-topology.svg) | Static preview for Markdown, with cross-cluster replication highlighted. |
| [source/group-dr-topology.html](source/group-dr-topology.html) | Editable HTML fragment containing the diagram content and drawing logic. |

All visible diagram labels and accessibility descriptions are in English.
The example uses Hong Kong AZs `hk-a` / `hk-b` and Singapore AZ `sg-a`.
These are illustrative AZ names, not provider identifiers.

### How the interaction works

- HTML supplies the two native buttons and an accessible status line.
- SVG draws Region / AZ / DC / Host boundaries, Node replicas, and replication arrows.
- CSS provides typography, colors, and selected-button appearance.
- JavaScript keeps one presentation choice (`local` or `dr`), updates arrow
  highlighting, and uses `ResizeObserver` to switch between horizontal and
  stacked layouts. It does not run Raft or call a control-plane service.

The standalone HTML contains the diagram, styles, and its compatibility wrapper.
It does not require Codex, a backend, a build step, or external script downloads
to view and interact with it. The optional `window.openai` state interface in
the source is supported by the exported wrapper; no assistant API is called.
Unused tooltip/icon CDN scripts from the export template have been removed.

### Include it in documentation

For Markdown, use a static image plus a link. Paths below assume the Markdown
file is in `docs/01-System-Architecture/`:

```markdown
![Group DR topology](assets/group-dr-topology.svg)

[Open interactive topology](assets/group-dr-topology.html)
```

Markdown renderers commonly sanitize scripts and iframes. A repository file
viewer may display the HTML source instead of executing it; download/open the
standalone file, or serve it as a static document. No deployment is required to
read the SVG preview.

For a documentation website that permits embedded HTML, copy the standalone
HTML to its static assets and embed it using the site's public asset URL:

```html
<iframe
  src="/assets/group-dr-topology.html"
  title="Group DR topology: Hong Kong and Singapore"
  width="100%"
  height="1400"
  loading="lazy"
  sandbox="allow-scripts"
  style="border:0">
</iframe>
```

Adjust the height for the documentation layout; narrow screens stack the sites.
Keep the image/link fallback when the hosting platform disallows iframes.

### Maintain the assets

Edit `source/group-dr-topology.html` first. The standalone file was exported
with the Visualize skill's `scripts/render.py` (version `1.0.49`); the renderer
is an authoring dependency only, not a reader dependency. With that skill
available, set `VISUALIZE_SKILL` to its installation directory and run from
the repository root:

```sh
python3 "$VISUALIZE_SKILL/scripts/render.py" \
  docs/01-System-Architecture/assets/source/group-dr-topology.html \
  docs/01-System-Architecture/assets/group-dr-topology.html \
  --title 'HyperRaft Group DR Topology — Hong Kong and Singapore' --force
```

The generic exporter includes optional external tooltip and icon scripts.
For this diagram's self-contained distribution, remove those unused external
script elements from the exported iframe document before committing an update.
Regenerate the SVG from the same drawing logic in the `dr` state at a width of
736 pixels, embedding its text styles and colors so it renders independently of the
HTML wrapper. The SVG is a derived snapshot, not a second editable design.

After an update, verify both buttons, English labels, desktop and narrow
layouts, the static preview, local documentation links, and absence of external
runtime resources. Keep the design's review/implementation status unchanged
unless separately authorized.
