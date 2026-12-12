'use strict';
let state = {parts: [], jobs: [], usage: []}, busy = false;
const $ = s => document.querySelector(s);
const escape = v => String(v).replace(/[&<>"']/g, c => ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
const labels = {RECEIVED:'Received',IN_REPAIR:'In repair',READY:'Ready',DELIVERED:'Delivered'};
function notice(text, error = false) { $('#notice').textContent = text; $('#notice').className = error ? 'error' : 'success'; }
function table(headers, rows) { return rows.length ? `<table><thead><tr>${headers.map(h=>`<th>${escape(h)}</th>`).join('')}</tr></thead><tbody>${rows.map(r=>`<tr>${r.map(c=>`<td>${c}</td>`).join('')}</tr>`).join('')}</tbody></table>` : '<p class="empty">No records to show. Add a record or adjust your search.</p>'; }
function options(selector, items) {
 const el=$(selector), old=el.value;
 el.innerHTML='<option value="">Select…</option>'+items.map(([id,text])=>`<option value="${escape(id)}">${escape(text)}</option>`).join('');
 if(items.some(([id])=>id===old)) el.value=old;
}
function render() {
 const threshold = Number($('#threshold').value || 0);
 const low = state.parts.filter(p=>p.quantity<=threshold).sort((a,b)=>a.quantity-b.quantity || a.id.localeCompare(b.id));
 const open=state.jobs.filter(j=>j.status!=='DELIVERED');
 const metrics=[['Active repairs',open.length],['Ready for pickup',state.jobs.filter(j=>j.status==='READY').length],['Stock units',state.parts.reduce((n,p)=>n+p.quantity,0)],['Low-stock parts',low.length]];
 $('#metrics').innerHTML=metrics.map(([label,n])=>`<article><span>${label}</span><strong>${n}</strong></article>`).join('');
 $('#priorities').innerHTML=`<p><strong>${state.jobs.filter(j=>j.status==='RECEIVED').length}</strong> jobs awaiting repair</p><p><strong>${state.parts.filter(p=>!p.quantity).length}</strong> parts out of stock</p><p><strong>${low.length}</strong> parts at or below ${escape(threshold)} units</p>`;
 const partQuery=$('#part-search').value.toLowerCase(), jobQuery=$('#job-search').value.toLowerCase();
 $('#part-table').innerHTML=table(['Part ID','Name','Available','Stock status','Action'],state.parts.filter(p=>(p.id+' '+p.name).toLowerCase().includes(partQuery)).map(p=>[escape(p.id),escape(p.name),p.quantity,`<span class="badge ${p.quantity<=threshold?'warn':''}">${p.quantity===0?'Out of stock':p.quantity<=threshold?'Low stock':'In stock'}</span>`,`<button data-delete="${escape(p.id)}" class="danger">Delete</button>`]));
 $('#job-table').innerHTML=table(['Job ID','Device','Reported issue','Status','Next step'],state.jobs.filter(j=>(j.id+' '+j.device+' '+j.issue).toLowerCase().includes(jobQuery)).map(j=>[escape(j.id),escape(j.device),escape(j.issue),`<span class="badge">${escape(labels[j.status])}</span>`,j.status==='DELIVERED'?'Complete':`<button data-advance="${escape(j.id)}">${{RECEIVED:'Start repair',IN_REPAIR:'Mark ready',READY:'Hand over'}[j.status]}</button>`]));
 $('#low-table').innerHTML=table(['Part ID','Name','Remaining'],low.map(p=>[escape(p.id),escape(p.name),p.quantity]));
 $('#usage-table').innerHTML=table(['Job ID','Part ID','Units used'],state.usage.map(r=>r.map(escape)));
 options('#job-select',state.jobs.filter(j=>['RECEIVED','IN_REPAIR'].includes(j.status)).map(j=>[j.id,`${j.id} · ${j.device}`]));
 options('#part-select',state.parts.filter(p=>p.quantity>0).map(p=>[p.id,`${p.name} (${p.quantity} available)`]));
 options('#restock-select',state.parts.map(p=>[p.id,`${p.id} · ${p.name}`]));
}
async function load() {
 const response=await fetch('/api/state');
 if(!response.ok) throw new Error('Could not refresh shop data. Check the server and database.');
 state=await response.json(); render();
}
async function action(data, form) {
 if(busy) return;
 busy=true; document.querySelectorAll('button').forEach(b=>b.disabled=true);
 try {
 const response=await fetch('/api/action',{method:'POST',body:new URLSearchParams(data)});
 const result=await response.json();
 if(!response.ok) throw new Error(result.error || 'Operation failed.');
 if(form) form.reset();
 try { await load(); notice('Saved successfully. Shop records are up to date.'); }
 catch(e) { notice('Saved, but refresh failed. Refresh data before making further changes.',true); }
 } catch(e) { notice(e.message,true); }
 finally { busy=false; document.querySelectorAll('button').forEach(b=>b.disabled=false); }
}
document.querySelectorAll('form').forEach(form=>form.addEventListener('submit',e=>{
 e.preventDefault(); const data=new FormData(form); data.set('action',form.dataset.action); action(data,form);
}));
document.addEventListener('click',e=>{
 const b=e.target.closest('button'); if(!b) return;
 if(b.dataset.tab) { document.querySelectorAll('.view').forEach(v=>v.hidden=v.id!==b.dataset.tab); document.querySelectorAll('nav button').forEach(n=>n.classList.toggle('active',n.dataset.tab===b.dataset.tab)); $('#title').textContent={overview:'Overview',jobs:'Repair jobs',inventory:'Inventory',reports:'Reports'}[b.dataset.tab]; }
 if(b.dataset.delete && confirm(`Delete unused part ${b.dataset.delete}? This cannot be undone.`)) action({action:'delete',id:b.dataset.delete});
 if(b.dataset.advance && confirm(`Advance job ${b.dataset.advance} to its next stage? Check all work and part usage first.`)) action({action:'advance',id:b.dataset.advance});
});
$('#refresh').onclick=()=>load().then(()=>notice('Shop data refreshed.')).catch(e=>notice(e.message,true));
['#part-search','#job-search','#threshold'].forEach(s=>$(s).addEventListener('input',render));
function download(name,rows) {
 const csv='\uFEFF'+rows.map(r=>r.map(v=>'"'+String(v).replace(/"/g,'""').replace(/^[=+@-]/,"'$&")+'"').join(',')).join('\r\n');
 const url=URL.createObjectURL(new Blob([csv],{type:'text/csv;charset=utf-8'}));
 const a=document.createElement('a'); a.href=url; a.download=name; a.click(); setTimeout(()=>URL.revokeObjectURL(url),1000);
}
$('#export-stock').onclick=()=>download('inventory.csv',[['id','name','quantity'],...state.parts.map(p=>[p.id,p.name,p.quantity])]);
$('#export-usage').onclick=()=>download('usage.csv',[['job_id','part_id','quantity'],...state.usage]);
load().then(()=>notice('Connected to your shop. All changes are saved to MySQL.')).catch(e=>notice(e.message,true));
