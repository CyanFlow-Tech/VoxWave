'use strict';
// The draft keeps its own text. Editing a library entry never changes a running reading.
function bindReadingStyles(){
 const presets=[
  ['natural','自然朗读',''],
  ['academic','学术演讲','用清晰、沉稳、自信的语气做学术报告。语速适中，突出关键词和逻辑对比，意群之间自然停顿。'],
  ['conference','国际会议','像在国际会议上正式发言一样朗读。发音清晰，语调自然克制，句与句之间留出思考的时间。'],
  ['ted','TED 演讲','像在台上向观众讲故事，亲切而有感染力。节奏有变化，在提出问题和说出重点前稍作停顿。'],
  ['slow','慢速跟读','请用舒缓的语气慢速朗读，吐字清晰，在意群之间自然停顿。'],
  ['chat','日常交流','像和朋友面对面聊天一样轻松自然。保持口语节奏，虚词轻读，连读流畅。']
 ].map(([id,name,text])=>({id,name,text,builtin:true}));
 const data=JSON.parse(voxwave.styles());
 data.saved??=[];
 const list=()=>[...presets,...data.saved];
 const find=id=>list().find(item=>item.id===id)||presets[0];
 const current=()=>list().find(item=>item.text===prompt.value.trim());
 const persist=()=>voxwave.saveStyles(JSON.stringify(data));
 const prompt=$('stylePrompt'),choice=$('styleChoice'),page=$('stylePage'),library=$('templateList');
 let enabled=false,editing=null,fromDraft=false,previousScroll=0;
 prompt.value=data.text??find(data.defaultId).text;
 function options(select,custom){
  select.replaceChildren();
  if(custom){const entry=new Option('自定义','');entry.disabled=true;select.add(entry)}
  for(const [title,items] of [['内置模板',presets],['我的收藏',data.saved]]){
   if(!items.length)continue;
   const group=document.createElement('optgroup');group.label=title;
   for(const item of items)group.appendChild(new Option(item.name,item.id));
   select.appendChild(group);
  }
 }
 function summary(){
  const item=current();choice.value=item?.id??'';
  pickers.sync(choice);
  $('styleSummary').textContent=($('voice').value||'')+(enabled?' · '+(item?.name||'自定义'):'');
  $('styleCount').textContent=prompt.value.length+' / 160';
  $('styleFavorite').disabled=!enabled||!!item;
  $('defaultStyle').textContent='默认 · '+find(data.defaultId).name;
 }
 function update(){data.text=prompt.value;persist();summary()}
 function apply(item){prompt.value=item.text;update()}
 function sync(){
  enabled=modelInfo.model==='17-q8';
  $('styleLimit').hidden=enabled;$('styleControls').hidden=!enabled;
  $('styleLimit').textContent='0.6B 仅支持选择音色。使用提示词请在设置中选择 1.7B。';
  prompt.disabled=choice.disabled=$('styleReset').disabled=!enabled;
  summary();
 }
 $('styleToggle').onclick=()=>{
  const box=$('styleOptions');box.hidden=!box.hidden;
  $('styleToggle').setAttribute('aria-expanded',String(!box.hidden));
  if(!box.hidden)$('styleCard').scrollIntoView({block:'nearest'});
 };
 $('voice').onchange=()=>{saveDraft();summary()};
 choice.onchange=()=>apply(find(choice.value));prompt.oninput=update;
 $('styleReset').onclick=()=>apply(find(data.defaultId));
 function panel(id,title){
  if(page.hidden){
   previousScroll=window.scrollY;
   $('edit').hidden=$('settings').hidden=$('tabs').hidden=true;
   $('settingsHead').hidden=page.hidden=false;
  }
  for(const p of ['styleLibrary','styleForm','styleConfirm'])$(p).hidden=p!==id;
  $('settingsTitle').textContent=title;$('styleIssue').textContent='';window.scrollTo(0,0);
 }
 function leave(){
  page.hidden=true;$('settingsTitle').textContent='设置';
  $('tabs').hidden=$('edit').hidden=!fromDraft;
  $('settingsHead').hidden=$('settings').hidden=fromDraft;
  refreshModel();window.scrollTo(0,previousScroll);
 }
 function preview(){
  const item=find(library.value),isDefault=find(data.defaultId)===item;
  $('templatePreview').textContent=item.text||'不加提示词，使用音色本身的自然语气。';
  $('templateInfo').textContent=enabled?(isDefault?'默认模板':''):'仅 1.7B 支持提示词';
  $('templateInfo').hidden=enabled&&!isDefault;
  $('templateEdit').hidden=$('templateDelete').hidden=!!item.builtin||!enabled;
  $('templateNew').hidden=$('templateApply').hidden=$('templateDefault').hidden=!enabled;
  $('templateDefault').disabled=isDefault;
 }
 function browse(id){
  fromDraft=false;options(library,false);library.value=find(id).id;pickers.sync(library);preview();panel('styleLibrary','朗读风格模板');
 }
 $('templatesLink').onclick=()=>browse(data.defaultId);
 library.onchange=preview;
 $('templateDefault').onclick=()=>{data.defaultId=library.value;apply(find(library.value));preview()};
 $('templateApply').onclick=()=>{apply(find(library.value));leave();toast('已应用到当前稿件')};
 function form(item,draft){
  fromDraft=draft;editing=item;
  $('templateName').value=item?.name||'';
  $('templatePrompt').value=draft?prompt.value:item?.text||'';
  panel('styleForm',draft?'收藏为模板':item?'编辑模板':'新增模板');
 }
 $('templateNew').onclick=()=>form(null,false);
 $('templateEdit').onclick=()=>form(find(library.value),false);
 $('styleFavorite').onclick=()=>form(null,true);
 $('styleForm').onsubmit=e=>{
  e.preventDefault();if(!enabled)return;
  const name=$('templateName').value.trim(),text=$('templatePrompt').value.trim();
  const other=list().filter(item=>item!==editing);
  const error=!name||!text?'请填写模板名称和提示词':other.some(item=>item.name===name)?'模板名称已存在':other.some(item=>item.text===text)?'已有相同提示词的模板':'';
  if(error){$('styleIssue').textContent=error;return}
  const item=editing||{id:'saved-'+Date.now()};
  const selected=editing&&current()===editing;
  item.name=name;item.text=text;if(!editing)data.saved.push(item);
  options(choice,true);
  if(fromDraft||selected)apply(item);else{persist();summary()}
  if(fromDraft){leave();toast('已收藏')}
  else browse(item.id);
 };
 $('templateDelete').onclick=()=>{
  $('deleteQuestion').textContent='删除「'+find(library.value).name+'」？当前稿件的提示词会保留。';
  panel('styleConfirm','删除模板');
 };
 $('removeStyle').onclick=()=>{
  const id=library.value;data.saved=data.saved.filter(item=>item.id!==id);
  if(data.defaultId===id)data.defaultId='natural';
  options(choice,true);update();browse(data.defaultId);
 };
 function back(){
  if(page.hidden)return false;
  if(!fromDraft&&$('styleLibrary').hidden)browse(library.value);else leave();
  return true;
 }
 $('keepStyle').onclick=$('templateCancel').onclick=back;
 options(choice,true);sync();
 return {sync,back,instruction:()=>enabled?prompt.value.trim():'',reset:()=>apply(find(data.defaultId)),restore:text=>apply({text})};
}
