#!/usr/bin/env node
/** Render the Markdown validator's Mermaid inventory in a real Chromium page.
 * Arguments: inventory.json mermaid.min.js playwright-package output-directory
 * Uses local dependencies only; the caller supplies pinned Mermaid and Playwright.
 */
const fs = require('node:fs');
const path = require('node:path');

async function main() {
    const [inventory, bundle, playwrightPath, output] = process.argv.slice(2);
    if (!output) throw new Error('Expected inventory, Mermaid bundle, Playwright package and output');
    const { chromium } = require(path.resolve(playwrightPath));
    const diagrams = JSON.parse(fs.readFileSync(inventory, 'utf8'));
    fs.mkdirSync(output, { recursive: true });
    const browser = await chromium.launch({ channel: 'chrome', headless: true });
    const results = [];
    try {
        const page = await browser.newPage({ viewport: { width: 1600, height: 1000 } });
        await page.setContent('<html><body><main id="drawing"></main></body></html>');
        await page.addScriptTag({ path: path.resolve(bundle) });
        await page.evaluate(() => mermaid.initialize({ startOnLoad: false, securityLevel: 'strict' }));
        for (let index = 0; index < diagrams.length; index++) {
            const diagram = diagrams[index];
            const name = String(index + 1).padStart(3, '0');
            try {
                const result = await page.evaluate(async ({ source, name }) => {
                    const { svg } = await mermaid.render(`diagram${name}`, source);
                    document.getElementById('drawing').innerHTML = svg;
                    const element = document.querySelector('#drawing svg');
                    const box = element.getBoundingClientRect();
                    if (box.width <= 0 || box.height <= 0) throw new Error('Empty SVG bounds');
                    return { svg, width: box.width, height: box.height };
                }, { source: diagram.source, name });
                fs.writeFileSync(path.join(output, `${name}.svg`), result.svg);
                if (diagram.file.includes('Domain-Model') || diagram.file.endsWith('02-Leadership.md')) {
                    await page.locator('#drawing').screenshot({ path: path.join(output, `${name}.png`) });
                }
                results.push({ file: diagram.file, line: diagram.line, svg: `${name}.svg`,
                    width: result.width, height: result.height, status: 'PASS' });
            } catch (error) {
                results.push({ file: diagram.file, line: diagram.line, status: 'FAIL', error: String(error) });
            }
        }
    } finally {
        await browser.close();
    }
    const summary = { renderer: 'Mermaid 11.12.0 / Chromium', total: results.length,
        passed: results.filter(result => result.status === 'PASS').length, results };
    fs.writeFileSync(path.join(output, 'mermaid-results.json'), JSON.stringify(summary, null, 2) + '\n');
    console.log(JSON.stringify({ total: summary.total, passed: summary.passed,
        failures: results.filter(result => result.status !== 'PASS') }, null, 2));
    if (summary.total !== summary.passed) process.exitCode = 1;
}
main().catch(error => { console.error(error); process.exitCode = 1; });
