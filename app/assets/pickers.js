'use strict';
// The hidden selects remain the single source of truth for the existing settings.
function bindPickers(){
 const menu=$('pickMenu'),list=$('pickOptions'),controls=new Map();
 let anchor=null;
 function sync(select){
  const entry=controls.get(select);if(!entry)return;
  const {button,name}=entry,value=select.selectedOptions[0]?.label||'';
  if(button.textContent!==value){button.textContent=value;button.setAttribute('aria-label',name+'，'+value)}
  button.disabled=select.disabled;
 }
 function close(){
  if(!menu.open)return false;
  anchor.setAttribute('aria-expanded','false');anchor.parentElement.classList.remove('expanded');
  menu.close();anchor=null;return true;
 }
 function open(select){
  if(select.disabled||document.querySelector('dialog[open]'))return;
  const {button,name}=controls.get(select);
  $('pickTitle').textContent=name;list.replaceChildren();list.setAttribute('aria-label',name);
  let group,selected;
  for(const option of select.options){
   if(option.disabled||option.hidden)continue;
   const parent=option.parentElement;
   if(parent.tagName==='OPTGROUP'&&parent!==group){
    group=parent;const title=document.createElement('small');title.textContent=group.label;list.append(title);
   }
   const row=document.createElement('button');row.type='button';row.textContent=option.label;
   row.setAttribute('role','option');row.setAttribute('aria-selected',String(option.selected));
   row.dataset.value=option.value;row.tabIndex=-1;
   if(option.selected){selected=row;row.dataset.endIcon='check'}
   row.onclick=()=>{
    close();if(select.disabled||select.selectedIndex===option.index)return;
    select.selectedIndex=option.index;select.dispatchEvent(new Event('change',{bubbles:true}));sync(select);
   };
   list.append(row);
  }
  selected??=list.querySelector('button');if(!selected)return;
  anchor=button;anchor.setAttribute('aria-expanded','true');anchor.parentElement.classList.add('expanded');
  selected.tabIndex=0;menu.showModal();selected.focus({preventScroll:true});
  list.scrollTop=selected.offsetTop-(list.clientHeight-selected.offsetHeight)/2;
 }
 for(const select of document.querySelectorAll('.picker select')){
  const button=document.createElement('button'),label=select.labels[0];
  const name=label?.textContent||select.getAttribute('aria-label')||$(select.getAttribute('aria-labelledby'))?.textContent||'';
  button.id=select.id+'Picker';button.type='button';button.className='pickValue';
  button.setAttribute('aria-haspopup','dialog');button.setAttribute('aria-expanded','false');button.setAttribute('aria-controls',menu.id);
  if(label)label.htmlFor=button.id;
  select.hidden=true;select.after(button);controls.set(select,{button,name});sync(select);
  button.onclick=()=>open(select);
  select.addEventListener('change',()=>sync(select));
 }
 menu.onkeydown=e=>{
  const rows=[...list.querySelectorAll('button')],i=rows.indexOf(document.activeElement);
  const next={ArrowDown:i+1,ArrowUp:i-1,Home:0,End:rows.length-1}[e.key];
  if(next==null)return;e.preventDefault();
  const target=rows[Math.max(0,Math.min(next,rows.length-1))];
  if(rows[i])rows[i].tabIndex=-1;target.tabIndex=0;target.focus();
 };
 // Ignore gestures that start inside the card, e.g. scrolling a long list.
 for(const dialog of [menu,$('menu'),$('synthesis'),$('deleteClip')]){
  const outside=e=>{
   if(e.target!==dialog)return false;
   const r=dialog.getBoundingClientRect();return e.clientX<r.left||e.clientX>r.right||e.clientY<r.top||e.clientY>r.bottom;
  };
  let down=false;
  dialog.addEventListener('pointerdown',e=>{down=outside(e)});
  dialog.addEventListener('click',e=>{if(down&&outside(e))goBack();down=false});
 }
 menu.oncancel=e=>{e.preventDefault();close()};
 document.addEventListener('pointerdown',()=>document.documentElement.classList.remove('keyboard'),true);
 document.addEventListener('keydown',e=>{if(['Tab','ArrowDown','ArrowUp'].includes(e.key))document.documentElement.classList.add('keyboard')},true);
 return {sync,close};
}
