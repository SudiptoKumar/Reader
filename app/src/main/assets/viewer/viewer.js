'use strict';
const $=id=>document.getElementById(id);
let zoom=1,currentName='',sheets=[],activeSheet=0;
const MAX=25*1024*1024;
function esc(s){return String(s??'').replace(/[&<>"']/g,c=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]))}
const TYPE_LABEL={docx:'Word document',doc:'Word document',xlsx:'Excel workbook',xls:'Excel workbook',csv:'CSV sheet',odt:'OpenDocument text',ods:'OpenDocument sheet',rtf:'Rich text',txt:'Text file',md:'Markdown'};
function setViewerHeader(name){
 const ext=(name.split('.').pop()||'').toLowerCase();
 $('fileTitle').textContent=name||'Reader';
 $('fileSub').textContent=TYPE_LABEL[ext]||'Document';
}
function setStatus(html){
 $('home').hidden=true;$('doc').hidden=true;$('status').hidden=false;$('status').innerHTML=html;
 $('homeBar').hidden=true;$('viewerBar').hidden=false;$('foot').hidden=true;
 $('sheetTabs').hidden=true;$('searchBar').hidden=true;
 setViewerHeader(currentName||'Reader');
}
function showDoc(html,name,keepZoom){
 $('home').hidden=true;$('status').hidden=true;
 const d=$('doc');d.hidden=false;d.innerHTML=html;
 $('homeBar').hidden=true;$('viewerBar').hidden=false;$('foot').hidden=false;
 currentName=name;setViewerHeader(name);if(!keepZoom)zoom=1;window.scrollTo(0,0);applyZoom();
}
function showHome(){
 $('doc').hidden=true;$('status').hidden=true;$('home').hidden=false;
 $('viewerBar').hidden=true;$('homeBar').hidden=false;$('foot').hidden=true;
 $('sheetTabs').hidden=true;$('searchBar').hidden=true;$('searchInput').value='';clearMarks();
}
function applyZoom(){$('doc').style.fontSize=(16*zoom)+'px';$('zoomLabel').textContent=Math.round(zoom*100)+'%'}
$('zoomIn').onclick=()=>{zoom=Math.min(2.2,zoom+.1);applyZoom()};
$('zoomOut').onclick=()=>{zoom=Math.max(.6,zoom-.1);applyZoom()};
$('backBtn').onclick=showHome;
function setTheme(t){
 document.documentElement.dataset.theme=t;
 $('sunIcon').hidden=t!=='dark';$('moonIcon').hidden=t==='dark';
 $('themeLight').classList.toggle('selected',t==='light');
 $('themeDark').classList.toggle('selected',t==='dark');
 try{localStorage.setItem('reader-theme',t)}catch(e){}
 if(window.ReaderBridge&&ReaderBridge.setTheme)ReaderBridge.setTheme(t==='dark');
}
$('themeBtn').onclick=()=>setTheme(document.documentElement.dataset.theme==='dark'?'light':'dark');
$('themeLight').onclick=()=>setTheme('light');
$('themeDark').onclick=()=>setTheme('dark');
try{setTheme(localStorage.getItem('reader-theme')==='light'?'light':'dark')}catch(e){setTheme('dark')}
$('settingsBtn').onclick=()=>{$('settingsPanel').hidden=false};
$('settingsClose').onclick=()=>{$('settingsPanel').hidden=true};
$('settingsPanel').addEventListener('click',e=>{if(e.target.id==='settingsPanel')$('settingsPanel').hidden=true});
function openPicker(){if(window.ReaderBridge)ReaderBridge.openPicker();else setStatus('<h2>Open a file</h2><p>File picker is available inside the Android app.</p>')}
$('openBtn').onclick=openPicker;$('openBig').onclick=openPicker;
$('exportBtn').onclick=()=>{if(window.ReaderBridge)ReaderBridge.printDoc(currentName||'Reader');else window.print()};
$('searchBtn').onclick=()=>{$('searchBar').hidden=!$('searchBar').hidden;if(!$('searchBar').hidden)$('searchInput').focus()};
$('searchClose').onclick=()=>{$('searchBar').hidden=true;clearMarks()};
function clearMarks(){document.querySelectorAll('mark').forEach(m=>m.replaceWith(document.createTextNode(m.textContent)));$('searchCount').textContent=''}
$('searchInput').addEventListener('input',e=>{
 clearMarks();const q=e.target.value.trim().toLowerCase();if(!q)return;let count=0;
 const walker=document.createTreeWalker($('doc'),NodeFilter.SHOW_TEXT);const nodes=[];
 while(walker.nextNode())nodes.push(walker.currentNode);
 for(const node of nodes){let text=node.nodeValue;const lower=text.toLowerCase();
  if(!lower.includes(q))continue;
  const frag=document.createDocumentFragment();let pos=0,idx;
  while((idx=lower.indexOf(q,pos))>=0){
   frag.appendChild(document.createTextNode(text.slice(pos,idx)));
   const mark=document.createElement('mark');mark.textContent=text.slice(idx,idx+q.length);
   frag.appendChild(mark);pos=idx+q.length;count++;}
  frag.appendChild(document.createTextNode(text.slice(pos)));
  node.parentNode.replaceChild(frag,node);}
 $('searchCount').textContent=count?count+' found':'Not found';
 const first=document.querySelector('mark');if(first)first.scrollIntoView({block:'center'});
});
/* ZIP reader: central directory + DecompressionStream inflate. Own code. */
async function unzip(buf){
 const view=new DataView(buf);let eocd=-1;
 for(let i=buf.byteLength-22;i>=Math.max(0,buf.byteLength-66000);i--){if(view.getUint32(i,true)===0x06054b50){eocd=i;break}}
 if(eocd<0)throw new Error('Not a valid Office zip file.');
 const count=view.getUint16(eocd+10,true);let off=view.getUint32(eocd+16,true);const files=new Map();
 if(count>4000)throw new Error('File has too many parts. Limit is 4000.');
 for(let n=0;n<count;n++){
  if(view.getUint32(off,true)!==0x02014b50)break;
  const method=view.getUint16(off+10,true),csize=view.getUint32(off+20,true),usize=view.getUint32(off+24,true);
  const nlen=view.getUint16(off+28,true),elen=view.getUint16(off+30,true),clen=view.getUint16(off+32,true);
  const lho=view.getUint32(off+42,true);
  const name=new TextDecoder().decode(new Uint8Array(buf,off+46,nlen));
  if(usize>60*1024*1024)throw new Error('One part of this file is too large.');
  const lnlen=view.getUint16(lho+26,true),lelen=view.getUint16(lho+28,true);
  const start=lho+30+lnlen+lelen;const comp=new Uint8Array(buf,start,csize);
  files.set(name,{method,comp,usize});
  off+=46+nlen+elen+clen;
 }
 async function read(name){
  const f=files.get(name);if(!f)return null;
  if(f.method===0)return f.comp.slice().buffer;
  if(f.method!==8)throw new Error('Unsupported compression in file.');
  const stream=new Blob([f.comp]).stream().pipeThrough(new DecompressionStream('deflate-raw'));
  return await new Response(stream).arrayBuffer();
 }
 return {files,read,has:n=>files.has(n),names:()=>[...files.keys()]};
}
function xml(text){return new DOMParser().parseFromString(text,'text/xml')}
function local(el,name){return [...el.getElementsByTagName('*')].filter(e=>e.localName===name)}
function attr(el,name){for(const a of el.attributes||[]){if(a.localName===name)return a.value}return ''}
function textOf(el){return el?el.textContent:''}
async function readText(zip,name){const b=await zip.read(name);return b?new TextDecoder().decode(b):null}
/* DOCX */
async function renderDocx(buf,name){
 const zip=await unzip(buf);const docXml=await readText(zip,'word/document.xml');
 if(!docXml)throw new Error('Word document content not found.');
 const rels={};const relXml=await readText(zip,'word/_rels/document.xml.rels');
 if(relXml){for(const r of local(xml(relXml),'Relationship'))rels[attr(r,'Id')]=attr(r,'Target')}
 const images={};
 for(const key of Object.keys(rels)){const target=rels[key];if(!/\.(png|jpe?g|gif|webp|bmp)$/i.test(target))continue;
  const path=target.startsWith('/')?target.slice(1):('word/'+target.replace(/^\.\.\//,'')).replace('word/word/','word/');
  const data=await zip.read(path)||await zip.read(target);
  if(data){const ext=path.split('.').pop().toLowerCase().replace('jpg','jpeg');
   images[key]='data:image/'+ext+';base64,'+b64(data)}}
 const doc=xml(docXml);const body=local(doc,'body')[0];let html='';
 function runHtml(r){
  let t='';for(const child of r.children){
   if(child.localName==='t')t+=esc(child.textContent);
   else if(child.localName==='tab')t+='&emsp;';
   else if(child.localName==='br'||child.localName==='cr')t+='<br>';
   else if(child.localName==='drawing'||child.localName==='pict'){
    for(const blip of local(child,'blip')){const id=attr(blip,'embed');if(images[id])t+='<img alt="Document image" src="'+images[id]+'">'}}}
  const props=local(r,'rPr')[0];
  if(props){if(local(props,'b').length)t='<strong>'+t+'</strong>';if(local(props,'i').length)t='<em>'+t+'</em>';
   if(local(props,'u').length)t='<u>'+t+'</u>';if(local(props,'strike').length)t='<s>'+t+'</s>'}
  return t;
 }
 function paraHtml(p){
  let inner='';for(const child of p.children){
   if(child.localName==='r')inner+=runHtml(child);
   else if(child.localName==='hyperlink'){for(const r of local(child,'r'))inner+=runHtml(r)}
   else if(child.localName==='smartTag'){for(const r of local(child,'r'))inner+=runHtml(r)}}
  let style='';const pPr=local(p,'pPr')[0];
  if(pPr){const st=local(pPr,'pStyle')[0];if(st)style=attr(st,'val')||''}
  const m=/Heading\s*([1-6])/i.exec(style)||(/Title/i.test(style)?[null,'1']:null);
  if(m)return '<h'+m[1]+'>'+inner+'</h'+m[1]+'>';
  if(/List/i.test(style))return '<li>'+inner+'</li>';
  return inner.trim()?'<p>'+inner+'</p>':'';
 }
 function tableHtml(tbl){
  let h='<div class="tableWrap"><table>';
  for(const tr of [...tbl.children].filter(c=>c.localName==='tr')){h+='<tr>';
   for(const tc of [...tr.children].filter(c=>c.localName==='tc')){h+='<td class="wrap">';
    for(const p of [...tc.children].filter(c=>c.localName==='p'))h+=paraHtml(p);h+='</td>'}
   h+='</tr>'}
  return h+'</table></div>';
 }
 let inList=false;
 for(const child of body.children){
  if(child.localName==='p'){const h=paraHtml(child);const isLi=h.startsWith('<li>');
   if(isLi&&!inList){html+='<ul>';inList=true}if(!isLi&&inList){html+='</ul>';inList=false}html+=h}
  else if(child.localName==='tbl'){if(inList){html+='</ul>';inList=false}html+=tableHtml(child)}
 }
 if(inList)html+='</ul>';
 showDoc(html||'<p class="muted">Document is empty.</p>',name);
}
function b64(buf){const bytes=new Uint8Array(buf);let s='';for(let i=0;i<bytes.length;i+=32768)s+=String.fromCharCode(...bytes.subarray(i,i+32768));return btoa(s)}
/* XLSX */
function colIndex(ref){const m=/^([A-Z]+)/.exec(ref||'');if(!m)return 0;let n=0;for(const c of m[1])n=n*26+(c.charCodeAt(0)-64);return n-1}
async function renderXlsx(buf,name){
 const zip=await unzip(buf);const shared=[];
 const ss=await readText(zip,'xl/sharedStrings.xml');
 if(ss)for(const si of local(xml(ss),'si'))shared.push(local(si,'t').map(t=>t.textContent).join(''));
 const wb=await readText(zip,'xl/workbook.xml');if(!wb)throw new Error('Excel workbook not found.');
 const wbDoc=xml(wb);const rels={};const relXml=await readText(zip,'xl/_rels/workbook.xml.rels');
 if(relXml)for(const r of local(xml(relXml),'Relationship'))rels[attr(r,'Id')]=attr(r,'Target');
 sheets=[];
 for(const sh of local(wbDoc,'sheet')){
  const title=attr(sh,'name')||'Sheet';let target=rels[attr(sh,'id')]||'';
  if(!target.startsWith('xl/'))target='xl/'+target.replace(/^\//,'');
  const sheetXml=await readText(zip,target);const rows=[];
  if(sheetXml){const doc=xml(sheetXml);
   for(const row of local(doc,'row')){const cells=[];
    for(const c of [...row.children].filter(e=>e.localName==='c')){
     const idx=colIndex(attr(c,'r'));const type=attr(c,'t');let val='';
     const v=local(c,'v')[0];const is=local(c,'is')[0];
     if(type==='s'&&v)val=shared[parseInt(v.textContent,10)]??'';
     else if(type==='inlineStr'&&is)val=local(is,'t').map(t=>t.textContent).join('');
     else if(v)val=v.textContent;
     while(cells.length<idx)cells.push('');cells[idx]=val;}
    rows.push(cells);}}
  sheets.push({title,rows});
 }
 if(!sheets.length)throw new Error('No sheets found.');
 activeSheet=0;renderSheet(name);
}
function renderSheet(name){
 const tabs=$('sheetTabs');tabs.hidden=false;tabs.innerHTML='';
 sheets.forEach((s,i)=>{const b=document.createElement('button');b.textContent=s.title;
  if(i===activeSheet)b.className='active';b.onclick=()=>{activeSheet=i;renderSheet(name)};tabs.appendChild(b)});
 const rows=sheets[activeSheet].rows;const maxCols=Math.max(1,...rows.map(r=>r.length));
 let h='<div class="tableWrap"><table>';
 rows.slice(0,2000).forEach((r,i)=>{h+='<tr>';for(let c=0;c<maxCols;c++){
  const tag=i===0?'th':'td';h+='<'+tag+'>'+esc(r[c]??'')+'</'+tag+'>'}h+='</tr>'});
 h+='</table></div>';
 if(rows.length>2000)h+='<p class="muted">Showing first 2000 rows of '+rows.length+'.</p>';
 showDoc(h,name,true);
}
/* CSV */
function parseCsv(text){
 const rows=[];let row=[],cell='',quoted=false;
 for(let i=0;i<text.length;i++){const c=text[i];
  if(quoted){if(c==='"'){if(text[i+1]==='"'){cell+='"';i++}else quoted=false}else cell+=c}
  else if(c==='"')quoted=true;
  else if(c===','){row.push(cell);cell=''}
  else if(c==='\n'){row.push(cell);rows.push(row);row=[];cell=''}
  else if(c!=='\r')cell+=c;}
 if(cell||row.length){row.push(cell);rows.push(row)}
 return rows;
}
function renderCsv(text,name){sheets=[{title:'CSV',rows:parseCsv(text)}];activeSheet=0;renderSheet(name)}
/* ODT / ODS */
async function renderOdf(buf,name,isSheet){
 const zip=await unzip(buf);const content=await readText(zip,'content.xml');
 if(!content)throw new Error('OpenDocument content not found.');
 const doc=xml(content);
 if(isSheet){sheets=[];
  for(const table of local(doc,'table')){const rows=[];
   for(const tr of local(table,'table-row')){const cells=[];
    for(const tc of [...tr.children].filter(e=>e.localName==='table-cell'||e.localName==='covered-table-cell')){
     const repeat=Math.min(50,parseInt(attr(tc,'number-columns-repeated')||'1',10));
     const val=local(tc,'p').map(p=>p.textContent).join(' ');
     for(let i=0;i<repeat;i++)cells.push(val);}
    if(cells.some(c=>c.trim()))rows.push(cells);}
   sheets.push({title:attr(table,'name')||'Sheet',rows});}
  activeSheet=0;renderSheet(name);return;}
 let html='';
 for(const el of local(doc,'text')[0]?.children||[]){
  if(el.localName==='h'){const lvl=Math.min(6,parseInt(attr(el,'outline-level')||'1',10));html+='<h'+lvl+'>'+esc(el.textContent)+'</h'+lvl+'>'}
  else if(el.localName==='p')html+='<p>'+esc(el.textContent)+'</p>';
  else if(el.localName==='list'){html+='<ul>';for(const li of local(el,'list-item'))html+='<li>'+esc(li.textContent)+'</li>';html+='</ul>'}}
 showDoc(html||'<p class="muted">Document is empty.</p>',name);
}
/* RTF + old binary */
function renderRtf(text,name){
 let t=text.replace(/\\par[d]?/g,'\n').replace(/\\tab/g,'\t')
  .replace(/\\'[0-9a-f]{2}/gi,'').replace(/\\[a-z]+-?\d* ?/gi,'').replace(/[{}]/g,'');
 showDoc('<pre>'+esc(t.trim())+'</pre>',name);
}
function renderBinaryText(buf,name,ext){
 const bytes=new Uint8Array(buf);let out='',run='';
 for(let i=0;i<bytes.length;i++){const b=bytes[i];
  if(b===0){if(run.length>=4)out+=run+'\n';run='';continue}
  if(b>=32&&b<127)run+=String.fromCharCode(b);
  else if(b===10||b===13){if(run.length>=4)out+=run+'\n';run=''}
  else{if(run.length>=4)out+=run+'\n';run=''}}
 if(run.length>=4)out+=run;
 const lines=out.split('\n').filter(l=>/[a-zA-Z]{3,}/.test(l)).slice(0,3000).join('\n');
 showDoc('<p class="muted">Old '+esc(ext.toUpperCase())+' file. Plain text view, layout may not match. Save as '+(ext==='doc'?'DOCX':'XLSX')+' for full view.</p><pre>'+esc(lines||'No readable text found.')+'</pre>',name);
}
async function openArrayBuffer(buf,name){
 try{
  if(buf.byteLength>MAX){setStatus('<h2>File too large</h2><p>'+esc(name)+' is over the 25 MB limit.</p>');return}
  $('sheetTabs').hidden=true;sheets=[];
  setStatus('<h2>Opening</h2><p class="muted">'+esc(name)+'</p>');
  const ext=(name.split('.').pop()||'').toLowerCase();
  if(ext==='docx')await renderDocx(buf,name);
  else if(ext==='xlsx')await renderXlsx(buf,name);
  else if(ext==='csv')renderCsv(new TextDecoder().decode(buf),name);
  else if(ext==='odt')await renderOdf(buf,name,false);
  else if(ext==='ods')await renderOdf(buf,name,true);
  else if(ext==='rtf')renderRtf(new TextDecoder().decode(buf),name);
  else if(ext==='doc'||ext==='xls')renderBinaryText(buf,name,ext);
  else if(ext==='txt'||ext==='md')showDoc('<pre>'+esc(new TextDecoder().decode(buf))+'</pre>',name);
  else setStatus('<h2>Unsupported file</h2><p>Reader opens DOCX, DOC, XLSX, XLS, CSV, ODT, ODS and RTF. This file is .'+esc(ext)+'.</p>');
 }catch(err){setStatus('<h2>Could not open file</h2><p>'+esc(err.message||err)+'</p><p class="muted">File may be damaged or password protected.</p>')}
}
window.ReaderApp={
 openFromBridge(name){fetch('current-file').then(r=>{if(!r.ok)throw new Error('File not available');return r.arrayBuffer()})
  .then(buf=>openArrayBuffer(buf,name)).catch(e=>setStatus('<h2>Could not open file</h2><p>'+esc(e.message)+'</p>'))},
 setRecent(json){
  let items=[];try{items=JSON.parse(json)}catch(e){}
  const box=$('recent');box.innerHTML='';
  if(!items.length){box.innerHTML='<p class="recent-empty">No recent files yet.</p>';return}
  const LETTER={docx:'W',doc:'W',xlsx:'X',xls:'X',csv:'C',odt:'O',ods:'O',rtf:'R',txt:'T',md:'M'};
  items.forEach((it,i)=>{const b=document.createElement('button');b.className='recent-item';
   const ext=(it.name.split('.').pop()||'').toLowerCase();
   b.innerHTML='<span class="recent-file-icon">'+(LETTER[ext]||'D')+'</span><span class="recent-detail"><strong>'+esc(it.name)+'</strong><small>'+esc(it.when||'')+'</small></span><span class="recent-chevron">\u203a</span>';
   b.onclick=()=>{if(window.ReaderBridge)ReaderBridge.openRecent(i)};box.appendChild(b)});
 },
 handleBack(){
  if(!$('settingsPanel').hidden){$('settingsPanel').hidden=true;return true}
  if(!$('searchBar').hidden){$('searchBar').hidden=true;clearMarks();return true}
  if($('home').hidden){showHome();return true}
  return false;
 },
 showHome(){showHome()}
};
