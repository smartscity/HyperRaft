// Render existing report sources in a real browser. Never writes into sourceRoot.
// Usage: REPORT_NODE_MODULES=/path/to/node_modules node this.cjs sourceRoot outputRoot
'use strict';

const fs = require('fs');
const path = require('path');
const crypto = require('crypto');
const {execFileSync} = require('child_process');

const modules = process.env.REPORT_NODE_MODULES;
if (!modules) throw new Error('REPORT_NODE_MODULES is required');
const {chromium} = require(path.join(modules, 'playwright'));
const sha256 = value => crypto.createHash('sha256').update(value).digest('hex');
const compare = (left, right) => left < right ? -1 : left > right ? 1 : 0;
const [sourceArg, outputArg] = process.argv.slice(2);
if (!sourceArg || !outputArg) throw new Error('sourceRoot and outputRoot are required');
const sourceRoot = fs.realpathSync(sourceArg);
const outputRoot = path.resolve(outputArg);
if (outputRoot === sourceRoot || outputRoot.startsWith(sourceRoot + path.sep)) {
    throw new Error('Output must be outside the report source tree');
}
if (fs.existsSync(outputRoot) && fs.readdirSync(outputRoot).length) {
    throw new Error('Output directory must be new or empty; stale receipts are forbidden');
}
fs.mkdirSync(outputRoot, {recursive: true});

const required = ['flow.en.mmd', 'flow.zh-CN.mmd', 'overview.en.svg', 'overview.zh-CN.svg'];
for (const file of required) {
    if (!fs.statSync(path.join(sourceRoot, file)).isFile()) throw new Error('Missing input: ' + file);
}
const sourceFiles = fs.readdirSync(sourceRoot).filter(file =>
    fs.statSync(path.join(sourceRoot, file)).isFile()).sort(compare);
const sourceHashes = () => Object.fromEntries(sourceFiles.map(file =>
    [file, sha256(fs.readFileSync(path.join(sourceRoot, file)))]));
const before = sourceHashes();
const sources = new Map();
for (const file of sourceFiles.filter(file => file.endsWith('.svg'))) {
    sources.set(file, {file, mermaid: false});
}
for (const file of sourceFiles.filter(file => file.endsWith('.mmd'))) {
    sources.set(file.replace(/\.mmd$/, '.svg'), {file, mermaid: true});
}
const files = [...sources.keys()].sort(compare);
const receipt = {
    status: 'RUNNING', sourceRoot, outputRoot, benchmarkRun: false,
    visualInspection: 'NOT_RUN: PNG files require a person or image-viewer review',
    mermaid: JSON.parse(fs.readFileSync(path.join(modules, 'mermaid/package.json'))).version,
    playwright: JSON.parse(fs.readFileSync(path.join(modules, 'playwright/package.json'))).version,
    scriptSha256: sha256(fs.readFileSync(__filename)),
    inputOrder: files.map(file => sources.get(file).file),
    sourceHashes: before, total: files.length, passed: 0, results: []
};
let browser;

async function render(source, outputFile, screenshot) {
    const page = await browser.newPage({viewport: {width: 1800, height: 1800}, deviceScaleFactor: 1});
    await page.route('**/*', route => route.abort());
    try {
        await page.setContent('<!doctype html><meta charset="utf-8"><style>html,body{margin:0;background:white}#drawing{display:inline-block}#drawing>svg{display:block}</style><div id="drawing"></div>');
        if (source.mermaid) {
            await page.addScriptTag({path: path.join(modules, 'mermaid/dist/mermaid.min.js')});
        }
        const code = fs.readFileSync(path.join(sourceRoot, source.file), 'utf8');
        const seed = 'hyperraft-delivery-stages-' + source.file + '-' + sha256(code).slice(0, 16);
        const inspected = await page.evaluate(async ({code, mermaidSource, seed, outputFile}) => {
            const drawing = document.querySelector('#drawing');
            if (mermaidSource) {
                mermaid.initialize({startOnLoad: false, securityLevel: 'strict', theme: 'neutral',
                    deterministicIds: true, deterministicIDSeed: seed, htmlLabels: false,
                    fontFamily: 'Arial, PingFang SC, sans-serif',
                    flowchart: {useMaxWidth: false, htmlLabels: false, nodeSpacing: 22, rankSpacing: 35}});
                const diagramId = 'hr-' + outputFile.replace(/[^A-Za-z0-9_-]/g, '-');
                const rendered = await mermaid.render(diagramId, code);
                drawing.innerHTML = rendered.svg;
            } else {
                const parsed = new DOMParser().parseFromString(code, 'image/svg+xml');
                if (parsed.querySelector('parsererror')) throw new Error('Input is not valid SVG XML');
                drawing.appendChild(document.importNode(parsed.documentElement, true));
            }
            await document.fonts.ready;
            const svg = drawing.querySelector('svg');
            if (!svg || drawing.querySelectorAll('svg').length !== 1) throw new Error('Expected one SVG');
            if (svg.querySelector('foreignObject')) throw new Error('HTML foreignObject is forbidden');
            const actual = svg.getBoundingClientRect();
            const box = svg.viewBox.baseVal;
            if (!(actual.width > 0 && actual.height > 0 && box.width > 0 && box.height > 0)) {
                throw new Error('Empty SVG dimensions');
            }
            const rootInverse = svg.getScreenCTM().inverse();
            const bounds = element => {
                const local = element.getBBox();
                const matrix = rootInverse.multiply(element.getScreenCTM());
                const points = [[local.x, local.y], [local.x + local.width, local.y],
                    [local.x, local.y + local.height], [local.x + local.width, local.y + local.height]]
                    .map(([x, y]) => new DOMPoint(x, y).matrixTransform(matrix));
                const xs = points.map(point => point.x), ys = points.map(point => point.y);
                return {left: Math.min(...xs), right: Math.max(...xs),
                    top: Math.min(...ys), bottom: Math.max(...ys)};
            };
            const outside = (b, left, right, top, bottom) => b.left < left - 1.5 || b.right > right + 1.5
                || b.top < top - 1.5 || b.bottom > bottom + 1.5;
            const texts = [...svg.querySelectorAll('text')].filter(element =>
                getComputedStyle(element).display !== 'none' && element.textContent.trim());
            const textOverflow = texts.map(element => ({text: element.textContent, bounds: bounds(element)}))
                .filter(item => outside(item.bounds, box.x, box.x + box.width, box.y, box.y + box.height));
            if (textOverflow.length) throw new Error('Text exceeds viewBox: ' + JSON.stringify(textOverflow));
            const resource = outputFile.startsWith('overview.');
            let resourceCheck = null;
            if (resource) {
                const expectedRows = [1, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12];
                const rows = texts.flatMap(element => {
                    const match = element.textContent.match(/^(\d+)\.\s/);
                    return match ? [Number(match[1])] : [];
                }).sort((a, b) => a - b);
                if (JSON.stringify(rows) !== JSON.stringify(expectedRows)) {
                    throw new Error('Unexpected resource position coverage: ' + JSON.stringify(rows));
                }
                if (!texts.some(element => element.textContent.includes('HyperRaft'))
                        || !texts.some(element => element.textContent.includes('JRaft'))) {
                    throw new Error('Both engine labels must be present');
                }
                const columns = {'#2678c0': [450, 950], '#bf7a28': [970, 1480]};
                const bars = [...svg.querySelectorAll('rect')].filter(element =>
                    Object.hasOwn(columns, element.getAttribute('fill')));
                const columnOverflow = [...texts, ...bars].flatMap(element => {
                    const column = columns[element.getAttribute('fill')];
                    if (!column) return [];
                    const b = bounds(element);
                    return outside(b, column[0], column[1], box.y, box.y + box.height)
                        ? [{text: element.textContent, bounds: b, column}] : [];
                });
                if (columnOverflow.length) throw new Error('Resource column overflow: ' + JSON.stringify(columnOverflow));
                if (!bars.length) throw new Error('No measured resource bars');
                resourceCheck = {status: 'PASS', rows, textColumns: 'PASS', bars: bars.length};
            }
            let sequentialCheck = null;
            if (outputFile.startsWith('sequential.')) {
                const expectedRows = ['1', '9', '12', '3+4', '5'];
                const rows = texts.flatMap(element => {
                    if (Number(element.getAttribute('x')) !== 65) return [];
                    const match = element.textContent.match(/^(1|9|12|3\+4|5)\s/);
                    return match ? [match[1]] : [];
                });
                if (JSON.stringify(rows) !== JSON.stringify(expectedRows)) {
                    throw new Error('Unexpected sequential position coverage: ' + JSON.stringify(rows));
                }
                const columnLimits = new Map([[770, [770, 980]], [1000, [1000, 1200]], [1220, [1220, 1470]]]);
                for (const element of texts) {
                    const x = Number(element.getAttribute('x'));
                    const column = columnLimits.get(x);
                    if (column && outside(bounds(element), column[0], column[1], box.y, box.y + box.height)) {
                        throw new Error('Sequential table column overflow: ' + element.textContent);
                    }
                }
                const bars = [...svg.querySelectorAll('rect')].filter(element => Number(element.getAttribute('height')) === 44);
                if (bars.length !== 10) throw new Error('Expected two five-part sequential bars');
                const byY = new Map();
                for (const bar of bars) {
                    const y = Number(bar.getAttribute('y'));
                    if (!byY.has(y)) byY.set(y, []);
                    byY.get(y).push(bar);
                }
                if (byY.size !== 2) throw new Error('Sequential bars must occupy two rows');
                for (const row of byY.values()) {
                    if (row.length !== 5) throw new Error('Each sequential bar must have five intervals');
                    let previousRight = 220;
                    for (const bar of row) {
                        const b = bounds(bar);
                        if (b.right <= b.left || Math.abs(b.left - previousRight) > 0.01
                                || outside(b, 220, 1340, box.y, box.y + box.height)) {
                            throw new Error('Sequential interval has a gap, overlap or invalid bound');
                        }
                        previousRight = b.right;
                    }
                }
                sequentialCheck = {status: 'PASS', rows, textColumns: 'PASS', adjacentIntervals: 'PASS', bars: bars.length};
            }
            for (const element of texts) {
                element.setAttributeNS('http://www.w3.org/XML/1998/namespace', 'xml:space', 'preserve');
            }
            const serialized = new XMLSerializer().serializeToString(svg);
            const reparsed = new DOMParser().parseFromString(serialized, 'image/svg+xml');
            if (reparsed.querySelector('parsererror')) throw new Error('Serialized SVG XML is invalid');
            return {svg: serialized, width: actual.width, height: actual.height,
                viewBox: {x: box.x, y: box.y, width: box.width, height: box.height},
                textCount: texts.length, textBounds: 'PASS: transformed coordinates',
                noForeignObject: true, resourceCheck, sequentialCheck};
        }, {code, mermaidSource: source.mermaid, seed, outputFile});
        if (screenshot) {
            await page.locator('#drawing > svg').screenshot({path: path.join(outputRoot, outputFile.replace(/\.svg$/, '.png'))});
        }
        return inspected;
    } finally {
        await page.close();
    }
}

(async () => {
    browser = await chromium.launch({channel: 'chrome', headless: true});
    receipt.browser = browser.version();
    for (const file of files) {
        const source = sources.get(file);
        const result = await render(source, file, true);
        if (source.mermaid) {
            const repeated = await render(source, file, false);
            if (result.svg !== repeated.svg) throw new Error(file + ': fresh-page deterministic rendering differs');
        }
        fs.writeFileSync(path.join(outputRoot, file), result.svg + '\n');
        const {svg, ...checks} = result;
        receipt.results.push({file, source: source.file, status: 'PASS', ...checks,
            sourceSha256: before[source.file], svgSha256: sha256(svg + '\n'),
            pngSha256: sha256(fs.readFileSync(path.join(outputRoot, file.replace(/\.svg$/, '.png')))),
            deterministicRepeat: source.mermaid ? 'PASS: identical serialized SVG in a fresh page' : 'N/A: static SVG'});
        receipt.passed++;
    }
    receipt.xmlCheck = JSON.parse(execFileSync(process.env.REPORT_PYTHON || 'python3', ['-c',
        'import json,pathlib,sys,xml.etree.ElementTree as E; files=sorted(pathlib.Path(sys.argv[1]).glob("*.svg")); [E.parse(p) for p in files]; print(json.dumps({"status":"PASS","parser":"Python ElementTree","files":[p.name for p in files]}))', outputRoot], {encoding: 'utf8'}));
    if (JSON.stringify(before) !== JSON.stringify(sourceHashes())) throw new Error('Source report files changed during rendering');
    receipt.sourceUnchanged = true;
    receipt.status = 'PASS';
})().catch(error => {
    receipt.status = 'FAIL';
    receipt.failure = error.stack || String(error);
    process.exitCode = 1;
}).finally(async () => {
    if (browser) await browser.close();
    fs.writeFileSync(path.join(outputRoot, 'render-results.json'), JSON.stringify(receipt, null, 2) + '\n');
    console.log(JSON.stringify({status: receipt.status, total: receipt.total, passed: receipt.passed,
        outputRoot, failure: receipt.failure}));
});
