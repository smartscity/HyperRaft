// Re-render from the checked-in Mermaid sources. Requires Mermaid and Playwright.
// HYPERRAFT_RENDER_MODULES selects the existing node_modules installation.
import {createServer} from 'node:http';
import {readFile, writeFile} from 'node:fs/promises';
import {dirname, join, resolve, extname, sep} from 'node:path';
import {fileURLToPath} from 'node:url';
import {createRequire} from 'node:module';
import {createHash} from 'node:crypto';
const directory=dirname(fileURLToPath(import.meta.url));
const modules=process.env.HYPERRAFT_RENDER_MODULES || '/tmp/hyperraft-delivery-render/node_modules';
const require=createRequire(join(modules,'package.json'));
const {chromium}=require('playwright');
const mermaidRoot=resolve(modules,'mermaid','dist');
const hash=bytes=>createHash('sha256').update(bytes).digest('hex');
const server=createServer(async(req,res)=>{
  try {
    if(req.url==='/') {
      res.setHeader('Content-Type','text/html; charset=utf-8');
      res.end('<!doctype html><html><meta charset="utf-8"><style>body{margin:20px;background:white}#figure{display:inline-block}</style><div id="figure"></div><script type="module">import mermaid from "/mermaid/mermaid.esm.min.mjs";window.mermaid=mermaid;</script></html>');
      return;
    }
    const target=resolve(mermaidRoot,decodeURIComponent(req.url.slice('/mermaid/'.length)));
    if(!req.url.startsWith('/mermaid/') || !target.startsWith(mermaidRoot+sep)) {res.writeHead(404);res.end();return;}
    res.setHeader('Content-Type',extname(target)==='.mjs'?'text/javascript':'application/octet-stream');
    res.end(await readFile(target));
  } catch(error) {res.writeHead(500);res.end(String(error));}
});
await new Promise(resolve=>server.listen(0,'127.0.0.1',resolve));
let browser;
try {
  browser=await chromium.launch({channel:'chrome',headless:true});
  const page=await browser.newPage({viewport:{width:1800,height:1800},deviceScaleFactor:1});
  await page.goto(`http://127.0.0.1:${server.address().port}/`);
  await page.waitForFunction(()=>Boolean(window.mermaid));
  await page.evaluate(()=>window.mermaid.initialize({startOnLoad:false,securityLevel:'strict',theme:'base',themeVariables:{fontFamily:'Arial, PingFang SC, sans-serif',fontSize:'16px'},flowchart:{htmlLabels:true,curve:'linear',nodeSpacing:24,rankSpacing:32}}));
  const results=[];
  for(const language of ['zh-CN','en']) {
    const stem=`architecture.${language}`;
    const source=await readFile(join(directory,`${stem}.mmd`),'utf8');
    const rendered=await page.evaluate(async({source,language})=>{
      const {svg}=await window.mermaid.render(`plan-${language}`,source);
      document.querySelector('#figure').innerHTML=svg;
      await document.fonts.ready;
      const element=document.querySelector('#figure svg');
      const box=element.viewBox.baseVal;
      element.style.maxWidth='none';
      element.setAttribute('width',String(Math.ceil(box.width)));
      element.setAttribute('height',String(Math.ceil(box.height)));
      const outer=element.getBoundingClientRect();
      const nodes=[...element.querySelectorAll('g.node')];
      const clipped=[];
      for(const label of element.querySelectorAll('.nodeLabel,.cluster-label')) {
        const r=label.getBoundingClientRect();
        if(r.left<outer.left-1||r.right>outer.right+1||r.top<outer.top-1||r.bottom>outer.bottom+1) clipped.push(label.textContent);
      }
      return {svg:new XMLSerializer().serializeToString(element),width:Math.ceil(box.width),height:Math.ceil(box.height),nodeCount:nodes.length,clipped};
    },{source,language});
    if(rendered.nodeCount!==14||rendered.clipped.length) throw Error(`Invalid rendering: ${JSON.stringify(rendered)}`);
    const svgBytes=Buffer.from(rendered.svg);
    await writeFile(join(directory,`${stem}.svg`),svgBytes);
    const png=await page.locator('#figure svg').screenshot({path:join(directory,`${stem}.png`)});
    results.push({language,status:'PASS',width:rendered.width,height:rendered.height,nodeCount:rendered.nodeCount,labelBounds:'PASS',mmdSha256:hash(source),svgSha256:hash(svgBytes),pngSha256:hash(png)});
  }
  await writeFile(join(directory,'render-verification.json'),JSON.stringify({status:'PASS',scope:'Diagram rendering only; no performance measurement',browser:browser.version(),mermaid:require('mermaid/package.json').version,playwright:require('playwright/package.json').version,results},null,2)+'\n');
  console.log(JSON.stringify(results.map(({language,width,height,nodeCount})=>({language,width,height,nodeCount}))));
} finally {if(browser)await browser.close();await new Promise(resolve=>server.close(resolve));}
