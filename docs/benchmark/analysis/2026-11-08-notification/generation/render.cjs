// Render all SVGs and Mermaid sources. Install mermaid, playwright and sharp
// outside the repository or set REPORT_NODE_MODULES and REPORT_SHARP.
const fs=require('fs'),path=require('path');
const modules=process.env.REPORT_NODE_MODULES||path.join(process.cwd(),'node_modules');
const sharp=require(process.env.REPORT_SHARP||path.join(modules,'sharp'));
const {chromium}=require(path.join(modules,'playwright'));
(async()=>{
 const [root,out]=process.argv.slice(2);if(!out)throw Error('root and output required');
 fs.mkdirSync(out,{recursive:true});
 const browser=await chromium.launch({channel:'chrome',headless:true});
 const page=await browser.newPage({viewport:{width:1800,height:1800},deviceScaleFactor:1});
 await page.setContent('<div id="drawing"></div>');
 await page.addScriptTag({path:path.join(modules,'mermaid/dist/mermaid.min.js')});
 await page.evaluate(()=>mermaid.initialize({startOnLoad:false,securityLevel:'strict',theme:'neutral',htmlLabels:false,fontFamily:'Arial, PingFang SC, sans-serif',flowchart:{useMaxWidth:false,htmlLabels:false,nodeSpacing:22,rankSpacing:35}}));
 const results=[];
 for(const file of fs.readdirSync(root).filter(x=>x.endsWith('.mmd'))){
  const code=fs.readFileSync(path.join(root,file),'utf8');
  const r=await page.evaluate(async code=>{const r=await mermaid.render('comparison',code);document.querySelector('#drawing').innerHTML=r.svg;const s=document.querySelector('#drawing svg'),b=s.getBoundingClientRect();if(!b.width||!b.height)throw Error('empty diagram');for(const t of s.querySelectorAll('text'))t.setAttributeNS('http://www.w3.org/XML/1998/namespace','xml:space','preserve');if(s.querySelector('foreignObject'))throw Error('nonportable HTML labels');return {svg:new XMLSerializer().serializeToString(s),width:b.width,height:b.height};},code);
  fs.writeFileSync(path.join(root,file.replace('.mmd','.svg')),r.svg);
 }
 for(const file of fs.readdirSync(root).filter(x=>x.endsWith('.svg'))){
  const svg=fs.readFileSync(path.join(root,file),'utf8');
  await page.evaluate(svg=>{document.querySelector('#drawing').innerHTML=svg;},svg);
  const overflow=await page.evaluate(()=>{const svg=document.querySelector('#drawing svg'),box=svg.viewBox.baseVal;return Array.from(svg.querySelectorAll('text')).filter(t=>{const b=t.getBBox();return b.x < -1|| b.x+b.width > box.x+box.width+1|| b.y < -1||b.y+b.height>box.y+box.height+1;}).map(t=>t.textContent);});
  // Mermaid text uses transformed local coordinates; parent SVG viewbox check
  // is applicable only to directly generated resource/leaf charts.
  if(!file.startsWith('flow.')&&overflow.length)throw Error(file+' text overflow: '+overflow.join('; '));
  await sharp(path.join(root,file)).png().toFile(path.join(out,file.replace('.svg','.png')));
  results.push({file,status:'PASS',textBounds:file.startsWith('flow.')?'Mermaid layout':'PASS'});
 }
 await browser.close();
 const result={mermaid:JSON.parse(fs.readFileSync(path.join(modules,'mermaid/package.json'))).version,total:results.length,passed:results.length,results};
 fs.writeFileSync(path.join(out,'render-results.json'),JSON.stringify(result,null,2)+'\n');
 console.log(JSON.stringify({total:result.total,passed:result.passed,mermaid:result.mermaid}));
})().catch(e=>{console.error(e);process.exitCode=1;});
