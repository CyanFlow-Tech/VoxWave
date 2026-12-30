'use strict';
const $=id=>document.getElementById(id),names=['Eric','Ryan','Ono Anna','Dylan','Sohee','Uncle Fu','Vivian','Aiden','Serena'];
const weak={a:'ə',an:'ən',and:'ən',the:'ðə',to:'tə',of:'əv',for:'fə',at:'ət',as:'əz',are:'ər',you:'jə',your:'jər',can:'kən',have:'əv',was:'wəz',were:'wər',from:'frəm',that:'ðət',them:'ðəm',but:'bət',is:'ɪz',it:'ɪt',we:'wi',in:'ɪn',on:'ən',with:'wɪð',or:'ər',he:'i',her:'ər',she:'ʃi',him:'ɪm',us:'əs',be:'bi',has:'əz',do:'də',does:'dəz',would:'wəd',could:'kəd',should:'ʃəd',than:'ðən'};
let job={},pages=[],groups=[],total=0,idx=0,at=0,g=0,key=0,mode='all',loop=false,running=false,wait=false,drag=false,marks=true,follow=true,manual=0,waitingTimer,notifyTimer,saveTimer,old='',lastWord=null,lastGroup=null;
const rate=()=>parseFloat($('speed').value),stamp=t=>Math.floor(t/60000)+':'+String(Math.floor(t/1000)%60).padStart(2,'0');
function toast(t){$('toast').textContent=t;$('toast').hidden=false;clearTimeout(notifyTimer);notifyTimer=setTimeout(()=>$('toast').hidden=true,3200)}
const modelNames={'06-q8':'0.6B Q8','17-q8':'1.7B Q8'};
let modelInfo={},returnToReader=false;
function show(page){
 if(fullBox)exitVideoFull();
 $('editVideo').pause();
 const reading=page===true,settings=page==='settings';
 document.body.classList.toggle('videoPractice',reading&&!!job.clip);
 if(settings||(reading?!job.clip:!fromClip))resetVideoDirection();
 if(settings&&$('settings').hidden)returnToReader=!$('reader').hidden;
 $('edit').hidden=reading||settings;$('reader').hidden=!reading;$('settings').hidden=!settings;
 $('tabs').hidden=settings;$('settingsHead').hidden=!settings;$('settingsTitle').textContent='设置';
 $('sources').hidden=true;$('resetAll').hidden=true;
 $('tab1').className=reading||settings?'':'chosen';$('tab2').className=reading?'chosen':'';
 if(settings)sourceSummary();
 $('bar').hidden=!reading||!pages.length;
 if(reading||settings)$('draft').blur();
 if(reading){if(job.clip)loadVideo(movie,job.clip);follow=true;refresh();if(lastWord)centerWord()}
 else{pauseAll();refreshModel();if(!settings&&fromClip)refreshClips(true);window.scrollTo(0,0)}
}
function goBack(){
 if(fullBox){exitVideoFull();return true}
 if(pickers.close())return true;
 for(const id of ['wordEdit','synthesis','menu','deleteClip'])if($(id).open){$(id).close();return true}
 if(readingStyles.back())return true;
 if(!$('sources').hidden){closeSources();return true}
 if(!$('settings').hidden){show(returnToReader);return true}
 if(!$('reader').hidden){show(false);return true}
 return false;
}
let clipState=null,fromClip=false,selectedClip='',clips=[],hasAlign=false;
let sourceVideo=null;
function loadVideo(target,id){
 if(sourceVideo?.id!==id){
  if(sourceVideo?.url)URL.revokeObjectURL(sourceVideo.url);
  for(const v of [$('editVideo'),movie]){
   v.removeAttribute('poster');
   if(v.hasAttribute('src')){v.pause();v.removeAttribute('src');v.load()}
  }
  sourceVideo=null;
 }
 if(!id||!voxwave.clipChunk)return;
 if(!sourceVideo){
  const data=sourceVideo={id,target,url:'',poster:voxwave.clipPoster(id)};
  if(data.poster)target.poster=data.poster;
  data.ready=(async()=>{
   const parts=[];let offset=0;
   while(data===sourceVideo){
    const raw=voxwave.clipChunk(id,offset);if(!raw)break;
    const s=atob(raw),bytes=new Uint8Array(s.length);
    for(let i=0;i<s.length;i++)bytes[i]=s.charCodeAt(i);
    parts.push(bytes);offset+=bytes.length;
    if(bytes.length<192*1024)break;
    if(parts.length%3===0)await new Promise(resolve=>setTimeout(resolve,0));
   }
   if(data!==sourceVideo)return;
   if(!offset){toast('原声片段读取失败');sourceVideo=null;return}
   data.url=URL.createObjectURL(new Blob(parts,{type:'video/mp4'}));
   data.target.src=data.url;data.target.load();
  })();
 }else{
  sourceVideo.target=target;
  if(sourceVideo.poster&&!target.hasAttribute('poster'))target.poster=sourceVideo.poster;
  if(sourceVideo.url&&target.src!==sourceVideo.url){target.src=sourceVideo.url;target.load()}
 }
}
function chooseSource(useClip){
 if(!useClip)resetVideoDirection();
 fromClip=useClip;$('draft').blur();$('editVideo').pause();
 $('textLink').setAttribute('aria-pressed',String(!useClip));$('clipsLink').setAttribute('aria-pressed',String(useClip));
 $('clips').hidden=!useClip;$('paper').hidden=$('styleCard').hidden=useClip;
 if(useClip)refreshClips(true);else updateMake();
}
function openClips(){
 const dialog=document.querySelector('dialog[open]');if(dialog)goBack();
 if(!$('stylePage').hidden){readingStyles.back();if(!$('stylePage').hidden)readingStyles.back()}
 show(false);chooseSource(true);
}
function selectClip(id){
 selectedClip=id;
 const preview=$('editVideo');$('previewBox').hidden=!id;
 if(!id)resetVideoDirection();
 loadVideo(preview,id);
 for(const row of $('clipList').querySelectorAll('.voice')){
  const on=row.dataset.clip===id;row.classList.toggle('selected',on);
  row.firstChild.setAttribute('aria-pressed',String(on));row.firstChild.dataset.icon=on?'check':'video';
 }
 updateMake();
}
function refreshClips(force=false){
 if(!fromClip||$('edit').hidden||document.hidden&&!force)return;
 const state=voxwave.captureState();if(state===clipState&&!force)return;clipState=state;
 hasAlign=voxwave.alignReady();const previous=clips[0]?.id;clips=JSON.parse(voxwave.clips());
 $('captureHelp').hidden=!state&&!!clips.length;
 $('captureHelp').textContent=state?state+'。轻点开始或结束，空闲时长按退出。':'轻点气泡开始，再点保存。录音权限仅用于内部声音。';
 const toggle=$('captureToggle');toggle.textContent=state?'退出截取':'开启悬浮气泡';toggle.dataset.icon=state?'circle-stop':'circle-dot';
 toggle.onclick=()=>{$('editVideo').pause();if(voxwave.captureState())voxwave.exitCapture();else voxwave.capture()};
 const list=$('clipList');list.replaceChildren();
 for(const item of clips){
  const row=node('div',list,'row voice'),play=node('button',row,'fill');row.dataset.clip=item.id;
  const name=node('span',play,'',new Date(item.date).toLocaleString('zh-CN',{hour12:false}));
  node('small',name,'',bytes(item.bytes)+(item.scored?' · 已生成':''));play.onclick=()=>selectClip(item.id);
  const del=node('button',row,'deleteClip');del.dataset.icon='trash-2';del.setAttribute('aria-label','删除片段');
  del.onclick=()=>{
   $('confirmClipDelete').onclick=()=>{
    if(!voxwave.deleteClip(item.id))toast(job.busy?'请先停止分析':'删除失败');
    else if(job.clip===item.id){resetPages();poll()}
    $('deleteClip').close();refreshClips(true)
   };
   $('deleteClip').showModal();
  };
 }
 const recent=clips[0]?.id||'';
 selectClip((previous&&previous!==recent)||!clips.some(c=>c.id===selectedClip)?recent:selectedClip);
}
function bytes(n){return n>=1e9?(n/1e9).toFixed(2)+' GB':n>=1e6?(n/1e6).toFixed(1)+' MB':n>=1000?Math.floor(n/1000)+' KB':n+' B'}
function sourceSummary(){
 const files=JSON.parse(voxwave.sources());
 const count=files.filter(f=>f.url!==f.defaultUrl).length;
 for(const id of Object.keys(modelNames)){
  const total=files.filter(f=>[id,'codec','align'].includes(f.id)).reduce((sum,f)=>sum+f.size,0);
  $('size-'+id).textContent=bytes(total);
 }
 $('sourceSummary').textContent=count?count+' 项自定义':'ModelScope';
}
function closeSources(){
 $('sources').hidden=true;$('settings').hidden=false;$('resetAll').hidden=true;$('settingsTitle').textContent='设置';
 sourceSummary();refreshModel();window.scrollTo(0,0);
}
function openSources(){
 const list=JSON.parse(voxwave.sources()),locked=!!modelInfo.download.active;
 $('settings').hidden=true;$('sources').hidden=false;$('settingsTitle').textContent='模型下载地址';
 $('resetAll').hidden=locked;$('sourceActions').hidden=locked;
 $('sourceNote').textContent=locked?'下载中，可查看和复制地址。请先暂停下载再编辑。':'默认从 ModelScope 下载。填写其他 HTTPS 直链可替换下载源，留空则使用默认值。已安装的模型不受影响。';
 $('sourceList').replaceChildren();
 for(const f of list){
  const card=document.createElement('section');card.className='voice';
  card.innerHTML='<div class="row"><b class="fill"></b><small></small></div><textarea rows="3" inputmode="url" spellcheck="false" autocomplete="off" autocapitalize="off" maxlength="4096"></textarea><div class="row tools"><small class="fill"></small><button>复制</button><button>恢复默认</button></div>';
  const field=card.querySelector('textarea'),badge=card.querySelector('small'),[copy,reset]=card.querySelectorAll('button');
  card.querySelector('b').textContent=f.title;card.querySelector('.tools small').textContent=bytes(f.size)+(f.installed?' · 已安装':'');
  field.setAttribute('aria-label',f.title+' 下载地址');field.value=f.url;field.placeholder=f.defaultUrl;field.readOnly=locked;reset.hidden=locked;
  f.field=field;
  field.oninput=()=>{
   const custom=field.value.trim()!==''&&field.value.trim()!==f.defaultUrl;
   badge.textContent=custom?'自定义':'默认';badge.classList.toggle('custom',custom);reset.disabled=field.value===f.defaultUrl;
   field.style.height='auto';field.style.height=(field.scrollHeight+2)+'px';
  };
  copy.onclick=()=>{const url=field.value.trim()||f.defaultUrl;if(!/^https:\/\//i.test(url))return toast('请填写 HTTPS 直链');voxwave.copySource(url);toast('地址已复制')};
  reset.onclick=f.reset=()=>{field.value=f.defaultUrl;field.oninput()};
  $('sourceList').appendChild(card);field.oninput();
 }
 $('resetAll').onclick=()=>list.forEach(f=>f.reset());
 $('saveSources').onclick=()=>{
  const values={};for(const f of list)values[f.id]=f.field.value.trim();
  const err=voxwave.saveSources(JSON.stringify(values));if(err)return toast(err);
  closeSources();toast('下载地址已保存');
 };
 window.scrollTo(0,0);
}
function drawDownload(d,ready,locked){
 const visible=d.active||!ready,partial=d.done>0,ratio=d.total?Math.min(d.done/d.total,1):0;
 $('downloadPanel').hidden=!visible||(!d.active&&!partial&&!d.error);
 $('download').hidden=!visible;$('preload').hidden=visible;
 $('downloadBar').value=ratio;$('downloadPercent').textContent=Math.floor(100*ratio)+'%';
 $('downloadBytes').textContent=bytes(d.done)+' / '+bytes(d.total);
 $('downloadSpeed').textContent=d.active&&!d.pausing&&d.speed?bytes(d.speed)+'/s':'';
 $('downloadStage').textContent=d.pausing?'正在暂停 '+d.title:d.active?d.stage:(d.error?'下载中断 · ':'已暂停 · ')+d.title;
 $('downloadError').hidden=!d.error;$('downloadError').textContent=d.error||'';
 $('download').disabled=d.active?d.pausing:!!locked;
 $('download').className=(d.active?'soft':'main')+' primary';
 $('download').textContent=d.active?(d.pausing?'正在暂停…':'暂停下载'):partial?(ratio===1?'继续校验':'继续下载'):d.error?'重新下载':'下载模型';
}
function updateMake(){
 const ready=modelInfo.ready;
 if(fromClip){
  const cached=clips.some(c=>c.id===selectedClip&&c.scored),missing=!hasAlign&&!cached;
  $('make').disabled=!!(job.busy||!selectedClip||missing);
  $('make').textContent=cached?'打开朗读谱':'生成朗读谱';
  $('setupHint').hidden=!missing||!selectedClip;
  if(missing)$('setupHint').innerHTML='请到<u>设置</u>下载逐词对齐模型';
  $('hint').hidden=!job.busy;$('hint').textContent=job.clip?'正在分析原声 '+(job.percent||0)+'%':'正在生成朗读谱';return;
 }
 $('make').textContent='生成朗读谱';
 const setup=!job.busy&&!ready;
 $('make').disabled=!!(job.busy||!$('draft').value.trim()||!ready||modelInfo.loading);
 $('setupHint').hidden=!setup;
 if(setup)$('setupHint').innerHTML=modelInfo.download.active?'模型下载中，去<u>设置</u>查看进度':'请到<u>设置</u>选择或下载模型';
 $('hint').textContent=job.busy?'正在生成 '+job.completed+' / '+job.paragraphs+' 段':modelInfo.loading?'模型加载中':'';
 $('hint').hidden=setup||!$('hint').textContent;
}
function refreshModel(actionError=''){
 // The saved default is independent of the book returned by voxwave.status().
 if(voxwave.modelStatus)modelInfo=JSON.parse(voxwave.modelStatus());
 readingStyles.sync();
 const {model,ready,loading,loaded,busy,error,download:d}=modelInfo,locked=busy||job.busy;
 $('loadTitle').textContent=modelNames[model];
 $('backend').value=modelInfo.cpuOnly?'cpu':'auto';$('backend').disabled=!!(locked||loading);
 $('backendNote').textContent=modelInfo.backend?'当前引擎：'+modelInfo.backend:modelInfo.cpuOnly?'只使用 CPU 合成，不需要重新下载模型。':'优先使用兼容的 NPU，不可用时自动切换到 CPU。';
 pickers.sync($('backend'));
 for(const radio of $('models').elements)radio.checked=radio.value===model;
 $('models').disabled=!!(locked||loading||d.active);
 $('cleanModels').disabled=!!(locked||loading||d.active);
 $('cleanHint').textContent=d.active?'请先暂停下载':locked||loading?'模型使用中':'模型和未完成下载';
 drawDownload(d,ready,locked||loading);
 $('preload').disabled=!!(locked||loading||loaded||!ready);
 const problem=actionError||error;
 let state='可预加载',note='提前将本机模型载入内存，可缩短首次生成的等待时间。';
 if(loading){state='加载中';note='正在将模型载入内存，可以返回稿件页等待。'}
 else if(d.active){state=d.pausing?'暂停中':d.stage.includes('校验')?'校验中':'下载中';note='可离开此页，下载完成后即可预加载。'}
 else if(!ready){state=d.error?'下载失败':d.done?'已暂停':'未下载';note=problem||`还需安装 ${d.count} 个文件，建议使用 Wi-Fi。已安装的组件不会重复下载。`}
 else if(problem){state='加载出错';note=problem}
  else if(loaded){state='已加载';note='可直接生成朗读谱。空闲 3 分钟或系统内存不足时会自动释放。'}
 if(locked)note='正在生成朗读谱，完成或停止后可切换或预加载模型。'+(problem?note:'');
 $('modelState').textContent=state;$('modelState').classList.toggle('warn',!d.active&&!loading&&(!ready||!!problem));
 $('loadNote').textContent=note;
 $('preload').textContent=loading?'加载中…':loaded?'已加载':problem&&ready?'重试预加载':'预加载模型';
 updateMake();
}
$('models').onchange=e=>{const err=voxwave.setModel(e.target.value);refreshModel();if(err)toast(err)};
$('backend').onchange=e=>{const err=voxwave.setCpuOnly(e.target.value==='cpu');refreshModel();if(err)toast(err)};
$('download').onclick=()=>{const err=modelInfo.download.active?voxwave.pauseDownload():voxwave.download();refreshModel();if(err)toast(err)};
$('preload').onclick=()=>{const err=voxwave.preload();refreshModel(err);if(err)toast(err)};
document.addEventListener('visibilitychange',()=>{if(!document.hidden&&$('reader').hidden)refreshModel()});
function saveDraft(){clearTimeout(saveTimer);voxwave.draftSave($('draft').value,$('voice').selectedIndex,marks)}
function changed(){let t=$('draft').value.trim();$('count').textContent=(t?t.split(/\s+/).length:0)+' 词';updateMake();clearTimeout(saveTimer);saveTimer=setTimeout(saveDraft,400)}
let previousStyle='';
function clearText(){
 if($('draft').value){
  old=$('draft').value;previousStyle=$('stylePrompt').value;$('draft').value='';
  if(!$('stylePrompt').disabled)readingStyles.reset();$('clear').textContent='撤销';
 }else if(old){
  $('draft').value=old;old='';readingStyles.restore(previousStyle);$('clear').textContent='清空';
 }
 changed();
}
function sample(){if($('draft').value)old=$('draft').value;$('draft').value='Before we begin, let me show you how a small change can make a big difference.\n\nToday I want to share a story about a friend who learned to see the world in a different way.';changed()}
function mark(toggle=true){if(toggle)marks=!marks;$('reader').classList.toggle('plain',!marks);$('marks').textContent=marks?'隐藏标注':'显示标注';if(toggle)saveDraft()}
function resetPages(){
 pauseAll();pages=[];groups=[];idx=at=g=total=0;mode='all';lastWord=lastGroup=null;setLoop(false);$('pages').replaceChildren();
 $('seek').max=0;$('seek').value=0;$('bar').hidden=true;
}
function generate(){
 pauseAll();$('editVideo').pause();saveDraft();
 const err=fromClip?voxwave.beginClip(selectedClip):voxwave.beginModel($('draft').value,$('voice').selectedIndex,readingStyles.instruction());
 if(err){refreshModel();return toast(err)}
 resetPages();poll();show(true);window.scrollTo(0,0);
}
function poll(){const was=job;job=JSON.parse(voxwave.status());updateMake();
 if(job.clip!==was.clip)bindVideo(job.clip);
 if(!job.total){$('empty').hidden=false;$('empty').textContent='还没有朗读谱';$('state').textContent=$('title').textContent='';$('progress').hidden=$('task').hidden=true;return}
 let before=pages.length;while(pages.length<job.ready&&pages.length<before+6){let raw=voxwave.page(pages.length);if(!raw)break;append(JSON.parse(raw))}
 if(job.clip){
  $('title').textContent='原声片段';$('progress').value=job.percent/100;$('progress').hidden=!job.busy;
  $('task').hidden=!!job.ready;$('task').textContent=job.busy?'停止':'重试';$('task').disabled=!!(job.busy&&job.cancel);
  $('state').textContent=job.error||(job.ready?stamp(total)+' · '+groups.length+' 个意群 · 长按单词可修改':job.busy?(job.cancel?'正在停止…':job.percent>=90?'分析音高与停顿':`识别英文中 ${job.percent}%`):'原声分析已停止');
  $('empty').hidden=true;
  if(before!==pages.length){$('bar').hidden=$('reader').hidden;refresh()}
  if(!job.busy&&was.busy&&fromClip)refreshClips(true);
  return;
 }
 $('title').textContent=names[job.voice]+' · GGML '+modelNames[job.model]+' · '+job.completed+'/'+job.paragraphs+' 段';$('progress').value=job.ready/job.total;$('progress').hidden=!job.busy;
 let incomplete=job.ready<job.total;
 $('state').textContent=job.error||(job.busy?(job.cancel?'正在停止…':job.done>job.ready?'逐词对齐与音高分析中':'正在合成第 '+Math.min(job.completed+1,job.paragraphs)+' 段'):(incomplete?'生成已暂停':'已完成 · '+stamp(total)+' · '+groups.length+' 个意群'));
 if(job.busy&&!job.cancel&&!job.error&&job.elapsed>0)$('state').textContent=`正在合成第 ${job.current} 段`;
 $('task').hidden=!incomplete;$('task').textContent=job.busy?'停止':'继续';$('task').disabled=job.busy&&job.cancel;
 $('empty').hidden=pages.length>0;if(!pages.length)$('empty').textContent=job.busy?'第一段做好后会自动出现在这里':'可以继续生成，或返回修改稿件';
 if(before!==pages.length){$('bar').hidden=$('reader').hidden;refresh();if(wait&&pages[idx+1])nextPage()}
 if(wait&&!job.busy&&!pages[idx+1])pauseAll();
}
function node(tag,parent,cls,txt){let el=document.createElement(tag);el.className=cls;if(txt!=null)el.textContent=txt;parent.appendChild(el);return el}
let live=null,clockFrame=0;
function scaleFor(p){let a=p.pitch.filter(x=>x>0).sort((a,b)=>a-b);let lo=a[Math.floor(a.length*.02)]||70,hi=Math.max(lo+45,a[Math.floor(a.length*.98)]||300);return hz=>90-80*Math.max(0,Math.min(1,(hz-lo)/(hi-lo)))}
function wordGraph(p,i,k,box){
 const w=p.words[k],prev=p.words[k-1],next=p.words[k+1];
 // CTC gives letter boundaries. Split short inter-letter gaps, but never bridge a measured pause.
 w.a=prev&&!prev[3]?Math.round((prev[2]+w[1])/2):Math.max(0,w[1]-35);
 // Letter alignment can end before the final vowel or resonant consonant dies away.
 w.b=next&&!w[3]?Math.round((w[2]+next[1])/2):Math.min(p.ms,w[2]+(next?50:120));
 if(prev)w.a=Math.max(w.a,prev.b);w.b=Math.max(w.a+1,w.b);
 const trace=w.trace=node('span',box,'trace'),step=p.pitchStep||20;
 const ns='http://www.w3.org/2000/svg',svg=document.createElementNS(ns,'svg');
 svg.setAttribute('viewBox','0 0 100 100');svg.setAttribute('preserveAspectRatio','none');
 // Clip each segment at the word edges. Batch segments by opacity instead of one SVG node per frame.
 const paths=new Map(),jump=2**.30;
 let last=-2,shade=-1;
 for(let j=Math.floor(w.a/step);j*step<w.b;j++){
  const a=p.pitch[j],b=p.pitch[j+1];
  if(!a||!b||Math.max(a,b)>jump*Math.min(a,b))continue;
  const level=p.pitchOpacity?Math.round((p.pitchOpacity[j]+p.pitchOpacity[j+1])/20):10;
  const point=t=>((t-w.a)*100/(w.b-w.a)).toFixed(2)+' '+p.y(a+(b-a)*(t/step-j)).toFixed(2);
  const start=last===j-1&&shade===level?'':'M'+point(Math.max(w.a,j*step));
  paths.set(level,(paths.get(level)||'')+start+'L'+point(Math.min(w.b,(j+1)*step)));
  last=j;shade=level;
 }
 for(const [level,path] of paths){const line=document.createElementNS(ns,'path');line.setAttribute('d',path);line.setAttribute('opacity',level/10);svg.appendChild(line)}
 trace.appendChild(svg);
 trace.onclick=e=>{let r=trace.getBoundingClientRect();setLoop(false);play(i,Math.min(p.ms-1,w.a+(w.b-w.a)*Math.max(0,Math.min(1,(e.clientX-r.left)/r.width))),'all')};
}
function clearMeter(){cancelAnimationFrame(clockFrame);if(live)live.classList.remove('live','voiced');live=null}
function track(p,t){let w=p.words.find(w=>t>=w.a&&t<w.b),hz=p.pitch[Math.floor(t/(p.pitchStep||20))]||0;
 if(live!==w?.trace){if(live)live.classList.remove('live','voiced');live=w?.trace;if(live)live.classList.add('live')}
 if(live){live.style.setProperty('--x',(t-w.a)*100/(w.b-w.a)+'%');live.classList.toggle('voiced',!!hz);if(hz)live.style.setProperty('--y',p.y(hz)+'%')}
}
function syncMeter(p,t){cancelAnimationFrame(clockFrame);let base=performance.now(),factor=rate(),limit=mode==='group'?groups[g].end:p.ms;
 function update(){let elapsed=performance.now()-base;if(!running||wait||elapsed>100)return;track(p,Math.min(limit-1,t+elapsed*factor));clockFrame=requestAnimationFrame(update)}update()}
function tail(p,start,end){
 // Work backwards within the last word. A gap costs real time, not zero voiced frames.
 const step=p.pitchStep||20,from=Math.ceil(start/step),runs=[],jump=2**.30;
 const valid=j=>p.pitch[j]>0&&(!p.pitchOpacity||p.pitchOpacity[j]>=40);
 let j=Math.min(p.pitch.length,Math.ceil(end/step))-1,limit=Math.max(from,j-Math.floor(500/step));
 while(j>=limit){
  if(!valid(j)){j--;continue}
  const last=j--;
  while(j>=limit&&valid(j)&&Math.max(p.pitch[j],p.pitch[j+1])<=jump*Math.min(p.pitch[j],p.pitch[j+1]))j--;
  if((last-j)*step<40)continue;
  if(!runs.length)limit=Math.max(from,last+1-Math.floor(340/step));
  else if((runs[runs.length-1].first-last-1)*step>60)break;
  runs.push({first:Math.max(j+1,limit),last});
 }
 if(runs.reduce((n,r)=>n+r.last-r.first+1,0)*step<120)return '';
 // Compare the ending with the nearest sustained turning point, not the preceding word.
 const width=Math.ceil(40/step),median=i=>{
  const a=p.pitch.slice(i-width+1,i+1).sort((a,b)=>a-b);
  return (a[Math.floor((width-1)/2)]+a[Math.floor(width/2)])/2;
 };
 const last=runs[0].last,finish=median(last);
 for(const {first,last:top} of runs){
  for(let i=top;i>=first+width-1;i--){
   if((last-i)*step<60)continue;
   const base=median(i),ratio=finish/base;
   if(ratio>=.91&&ratio<=1.1)continue;
   // A sudden pitch halving/doubling is ambiguous without a lead-in in the same direction.
   if(top!==last&&(ratio<.63||ratio>1.59)){
    if(top-first+1<2*width)return '';
    const lead=(p.pitch[top]+p.pitch[top-1])/(2*median(top-width));
    if(ratio<1?lead>.97:lead<1.03)return '';
   }
   return ratio>1?'arrow-up-right':'arrow-down-right';
  }
 }
 return 'arrow-right';
}
function cue(unit,cls,icon,label,text=''){
 const mark=node('span',unit,cls,text);mark.dataset.icon=icon;mark.setAttribute('aria-label',label);
}
function wordText(w,text){
 w[0]=text;w.el.textContent=text;w.el.dataset.ipa=weak[text.toLowerCase().replace(/[^a-z]/g,'')]||'';
}
const wordDialog=$('wordEdit'),wordInput=$('wordInput');
let wordEditScroll=0,wordEditClosed=0;
function editWord(p,k){
 const clip=job.clip,w=p.words[k],before=w[0];
 if(!clip||pages[0]!==p||wordDialog.open||$('reader').hidden)return;
 pauseAll();wordEditScroll=window.scrollY;wordInput.value=before;$('wordError').textContent='';
 $('wordForm').onsubmit=e=>{
  e.preventDefault();const text=wordInput.value.trim();
  if(text===before)return wordDialog.close();
  const result=JSON.parse(voxwave.editWord(clip,k,before,text));
  if(typeof result==='string'){$('wordError').textContent=result;wordInput.focus();return}
  wordText(w,text);
  result.forEach((link,offset)=>{
   const item=p.words[Math.max(0,k-1)+offset];if(item[5]===link)return;
   item[5]=link;const unit=item.el.closest('.unit');
   if(link)cue(unit,'join','link-2','连读');else unit.querySelector('.join')?.remove();
  });
  wordDialog.close();
 };
 wordDialog.showModal();wordInput.focus();wordInput.select();
}
wordInput.oninput=()=>$('wordError').textContent='';
wordDialog.onclose=()=>{
 $('wordForm').onsubmit=null;
 if(!$('reader').hidden)window.scrollTo(0,wordEditScroll);
 wordEditClosed=Date.now();
};
function bindWordHold(p,k){
 const el=p.words[k].el;let timer,held=false;
 const cancel=()=>clearTimeout(timer);
 el.oncontextmenu=e=>e.preventDefault();
 el.onpointerdown=e=>{
  cancel();held=false;if(!e.isPrimary||e.button!==0)return;
  const x=e.clientX,y=e.clientY;
  el.onpointermove=m=>{if(Math.hypot(m.clientX-x,m.clientY-y)>10)cancel()};
  timer=setTimeout(()=>{held=true;editWord(p,k)},500);
 };
 el.onpointerup=el.onpointercancel=el.onpointerleave=cancel;
 el.addEventListener('touchend',e=>{if(held&&e.cancelable)e.preventDefault()},{passive:false});
 el.addEventListener('click',e=>{if(held||wordDialog.open){held=false;e.stopImmediatePropagation()}},true);
}
function showSynthesis(section){
 const p=section.last,paired=p.pairMs>0;
 const audio=paired?p.pairAudioMs:section.audio,time=paired?p.pairMs:section.time;
 const valid=audio>0&&time>0;
 $('statsTitle').textContent=paired?'合成速度 · 两段合计':`第 ${p.para} 段 · 合成速度`;
 $('statsGraph').hidden=!valid;
 $('statsNote').textContent=!valid?'未记录完整合成时间':section.cached?'上次合成记录':'';
 if(valid){
  const scale=100/Math.max(audio,time);
  $('statsRate').textContent=(audio/time).toFixed(2)+'× 实时';
  $('statsFrames').textContent=(audio/80*1000/time).toFixed(1)+' 帧/秒';
  $('audioDuration').textContent=(audio/1000).toFixed(2)+' 秒';
  $('synthDuration').textContent=(time/1000).toFixed(2)+' 秒';
  $('audioFill').style.width=audio*scale+'%';$('timeFill').style.width=time*scale+'%';
 }
 $('synthesis').showModal();
}
function append(p){let i=pages.length,prev=pages[i-1];p.base=total;total+=p.ms;pages.push(p);
 p.para??=i+1;p.paraEnd??=true;
 let section=prev?.para===p.para?prev.section:null;
 if(!section){
  const el=node('article',$('pages'),''),row=node('div',el,'row');
  section={el,num:node('b',row,'num fill'),wrap:node('div',el,'words'),start:p.base,audio:0,time:0,cached:false};
  node('button',row,'soft','听这段').onclick=()=>{setLoop(false);play(i,0,'section')};
  const chart=section.chart=node('button',row,'statsButton');
  chart.dataset.icon='chart-column';chart.setAttribute('aria-label',`查看第 ${p.para} 段合成速度`);
  chart.setAttribute('aria-haspopup','dialog');chart.onclick=()=>showSynthesis(section);
 }
 p.section=section;p.el=section.el;section.audio+=p.ms;section.time+=p.synthMs||NaN;section.cached||=p.cached;
 section.num.textContent=String(p.para).padStart(2,'0')+'  /  '+stamp(total-section.start);
 section.last=p;section.chart.hidden=!p.paraEnd||!(p.pairMs>0||section.time>0);
 let wrap=section.wrap,from=0;p.y=scaleFor(p);let review=new Set(p.review||[]);
 p.words.forEach((w,k)=>{let [text,start,end,pa,level,link]=w,gi=groups.length;
 let unit=node('span',wrap,'unit'),box=node('span',unit,'syll');wordGraph(p,i,k,box);
  w.g=gi;w.el=node('span',box,'w '+(level>0?'strong':level<0?'weak':'')+(review.has(k)?' check':''));wordText(w,text);
  if(p.original)bindWordHold(p,k);
  w.el.onclick=()=>{g=gi;if(loop)groupPlay();else play(i,start,'all')};
  if(link)cue(unit,'join','link-2','连读');
  if(pa>=100)cue(unit,'pa','tally-1','停顿 '+(pa/1000).toFixed(2)+' 秒',(pa/1000).toFixed(2)+'s');
  if(k===p.words.length-1||(/[.?!][”’"')]*$/.test(text)&&!/^(mr|mrs|ms|dr|prof|e\.g|i\.e|[a-z])\.$/i.test(text))){
   const icon=tail(p,start,Math.min(w.b,end+120,p.words[k+1]?.[1]??p.ms));
   if(icon)cue(unit,'pa',icon,{'arrow-up-right':'升调','arrow-down-right':'降调','arrow-right':'平调'}[icon]);
  }
  if(pa>=100||k===p.words.length-1||(p.original&&p.words[k+1][1]-end>300)){
   const a=from?Math.max(p.words[from-1][2],p.words[from][1]-55):p.original?Math.max(0,p.words[0][1]-80):0;
   groups.push({i,from,to:k,start:a,end:k===p.words.length-1&&!p.original?p.ms:Math.min(p.ms,end+(p.original?100:55))});from=k+1}});
 let tips=section.tips??=new Set();if(!p.aligned)tips.add('词位估算');if(p.review==null)tips.add('未完成转写核对');else if(review.size)tips.add('虚线词建议复听');if(p.tail>1500)tips.add('结尾静音较长');if(tips.size)(section.note??=node('div',p.el,'review')).textContent=[...tips].join(' · ');$('seek').max=total;
}
function refresh(){let p=pages[idx];if(!p)return;let word=p.words[0];for(let w of p.words){if(w.a>at)break;word=w}if(mode!=='group')g=word.g;let z=groups[g];if(!z)return;
 if(z!==lastGroup){if(lastGroup){let old=pages[lastGroup.i];old.el.classList.remove('current');for(let k=lastGroup.from;k<=lastGroup.to;k++)old.words[k].el.classList.remove('focus');if(old!==p)track(old,-1)}p.el.classList.add('current');for(let k=z.from;k<=z.to;k++)p.words[k].el.classList.add('focus');lastGroup=z}
  if(word.el!==lastWord){if(lastWord)lastWord.classList.remove('now');lastWord=word.el;lastWord.classList.add('now');if(!$('reader').hidden&&running&&Date.now()>manual)centerWord()}
  if(!drag)$('seek').value=p.base+at;$('where').textContent='第 '+p.para+' 段 · 意群 '+(g+1)+' / '+groups.length;$('when').textContent=stamp(p.base+at)+' / '+stamp(total);$('pp').textContent=wait?'取消接续':running?'暂停':mode==='all'&&idx===0&&at===0?'全文播放':'继续播放';
  $('pp').dataset.icon=wait?'circle-stop':running?'pause':'play';
}
function centerWord(){
 if(!lastWord||$('reader').hidden||fullBox)return;
 const r=lastWord.parentNode.getBoundingClientRect(),top=$('summary').getBoundingClientRect().bottom+8,bottom=innerHeight-$('bar').offsetHeight-12;
 if(r.top<top||r.bottom>bottom)window.scrollBy({top:(r.top+r.bottom-top-bottom)/2,behavior:running?'smooth':'auto'});
}
const movie=$('practiceVideo');let movieFrame=0;
let fullBox=null,videoDirection=0,priorDirection=0,resizeTimer;
function resetVideoDirection(){
 if(videoDirection){videoDirection=0;voxwave.videoWindow(false,0)}
}
function exitVideoFull(){
 if(!fullBox)return;
 const box=fullBox;fullBox=null;videoDirection=priorDirection;
 box.classList.remove('full');document.body.classList.remove('videoFull');
 const button=box.querySelector('.expandVideo');button.dataset.icon='maximize';button.setAttribute('aria-label','全屏');
 voxwave.videoWindow(false,videoDirection);box.reveal();requestAnimationFrame(centerWord);
}
function videoTools(v){
 const box=v.parentElement,practice=v===movie,tools=node('div',box,'videoTools');
 function action(cls,icon,label,fn){
  const b=node('button',tools,cls);b.dataset.icon=icon;b.setAttribute('aria-label',label);b.onclick=fn;return b;
 }
 const pp=action('videoToggle','play','播放',()=>{
  if(practice){if(pages.length)toggle();else toast('朗读谱生成后即可播放')}
  else if(v.paused)v.play().catch(e=>{if(e.name!=='AbortError')toast('无法播放原声片段')});else v.pause();
 });
 const slider=node('input',tools,''),time=node('time',tools,'');
 slider.type='range';slider.step='0.01';slider.min='0';slider.value='0';slider.setAttribute('aria-label','视频进度');
 action('turnVideo','rotate-cw','旋转屏幕',()=>{
  videoDirection=innerWidth>innerHeight?2:1;voxwave.videoWindow(!!fullBox,videoDirection);box.reveal();
 });
 const expand=action('expandVideo','maximize','全屏',()=>{
  if(fullBox){exitVideoFull();return}
  fullBox=box;priorDirection=videoDirection;
  if(v.videoWidth&&v.videoHeight)videoDirection=v.videoWidth>v.videoHeight?1:2;
  box.classList.add('full');document.body.classList.add('videoFull');
  expand.dataset.icon='minimize';expand.setAttribute('aria-label','退出全屏');
  voxwave.videoWindow(true,videoDirection);box.reveal();
 });
 let hideTimer,scrubbing=false;
 box.reveal=()=>{
  clearTimeout(hideTimer);box.classList.remove('quiet');
  if(!v.paused&&!scrubbing)hideTimer=setTimeout(()=>box.classList.add('quiet'),2400);
 };
 function sync(){
  const end=practice&&total?total/1000:Number.isFinite(v.duration)?v.duration:0;
  slider.max=end;if(!scrubbing)slider.value=v.currentTime;
  time.textContent=stamp(1000*slider.value)+' / '+stamp(1000*end);
 }
 slider.oninput=()=>{scrubbing=true;box.reveal();sync()};
 slider.onpointerdown=()=>{clearTimeout(hideTimer)};
 slider.onpointercancel=()=>{scrubbing=false;sync();box.reveal()};
 slider.onchange=()=>{
  const t=+slider.value;scrubbing=false;
  if(practice&&pages.length){
   const ms=Math.min(total-25,Math.round(t*1000));setLoop(false);
   if(running)play(0,ms,'all');else{mode='all';at=ms;v.currentTime=ms/1000;refresh()}
  }else v.currentTime=t;
  box.reveal();
 };
 v.onloadedmetadata=()=>{
  if(practice)document.body.classList.toggle('tallVideo',v.videoHeight>v.videoWidth);
  sync();box.reveal();
 };
 v.ontimeupdate=sync;
 v.onpause=v.onplay=()=>{
  pp.dataset.icon=v.paused?'play':'pause';pp.setAttribute('aria-label',v.paused?'播放':'暂停');box.reveal();
 };
 v.onclick=()=>{if(!v.paused&&!box.classList.contains('quiet'))box.classList.add('quiet');else box.reveal()};
}
videoTools($('editVideo'));videoTools(movie);
window.addEventListener('resize',()=>{
 clearTimeout(resizeTimer);resizeTimer=setTimeout(()=>{if(job.clip&&!wordDialog.open&&(running||Date.now()-wordEditClosed>600))centerWord()},130);
});
function bindVideo(id){
 document.body.classList.remove('folded','tallVideo');
 $('reader').classList.toggle('original',!!id);$('foldVideo').hidden=$('practiceBox').hidden=movie.hidden=!id;
 $('foldVideo').setAttribute('aria-expanded','true');$('menu').querySelector('button').hidden=!!id;
 if(id){loadVideo(movie,id);movie.playbackRate=rate()}
 else loadVideo(movie,'');
}
$('foldVideo').onclick=()=>{
 $('practiceBox').hidden=movie.hidden=!movie.hidden;document.body.classList.toggle('folded',movie.hidden);
 $('foldVideo').setAttribute('aria-expanded',String(!movie.hidden));centerWord();
};
async function startVideo(k,end){
 if(!movie.hasAttribute('src')){await sourceVideo?.ready;if(k!==key)return;if(!movie.hasAttribute('src')){pauseAll();return}}
 cancelAnimationFrame(movieFrame);movie.pause();movie.currentTime=at/1000;movie.playbackRate=rate();
 let last=-100;
 function frame(){
  if(k!==key||!running)return;
  const t=Math.round(movie.currentTime*1000);
  if(movie.ended||(!movie.seeking&&t>=end)){
   movie.pause();ended(k);if(!running)movie.currentTime=at/1000;return;
  }
  if(!movie.seeking&&Math.abs(t-last)>=35){last=t;position(k,t)}
  movieFrame=requestAnimationFrame(frame);
 }
 movie.play().then(()=>{if(k===key)frame()}).catch(()=>{if(k===key){pauseAll();toast('无法播放原声片段')}});
}
function pauseAll(){clearMeter();clearTimeout(waitingTimer);cancelAnimationFrame(movieFrame);movie.pause();$('editVideo').pause();running=wait=false;key++;voxwave.pause();refresh()}
function play(i,t,m){let p=pages[i];if(!p)return;clearMeter();clearTimeout(waitingTimer);wait=false;mode=m;idx=i;at=Math.max(0,Math.floor(t));running=true;let end=m==='group'?groups[g].end:p.ms;if(job.clip)startVideo(++key,end);else voxwave.play(i,at,end,++key,rate());refresh()}
function position(k,t){if(k!==key||!running||wait)return;at=t;refresh();syncMeter(pages[idx],t)}
function nextPage(){wait=false;play(idx+1,0,mode)}
function ended(k){if(k!==key)return;clearMeter();if(mode==='group'&&loop){waitingTimer=setTimeout(groupPlay,260);return}
 const more=mode==='all'||(mode==='section'&&!pages[idx].paraEnd);
 if(more&&pages[idx+1]){nextPage();return}if(more&&idx+1<job.total&&(job.busy||idx+1<job.ready)){wait=true;refresh();return}
 running=false;at=mode==='group'?groups[g].start:0;if(mode==='all')idx=0;if(mode==='section')while(idx>0&&pages[idx-1].para===pages[idx].para)idx--;refresh();$('pp').textContent=mode==='all'?'全文播放':'重听';$('pp').dataset.icon=mode==='all'?'play':'rotate-ccw'}
function toggle(){if(running||wait)pauseAll();else play(idx,at,mode)}
function all(){setLoop(false);play(0,0,'all')}
function groupPlay(){let z=groups[g];if(z)play(z.i,z.start,'group')}
function jump(d){g=Math.max(0,Math.min(groups.length-1,g+d));manual=0;groupPlay()}
function setLoop(v){loop=v;$('loop').classList.toggle('on',loop);$('loop').textContent=loop?'循环中':'循环本组'}
function toggleLoop(){setLoop(!loop);if(loop)groupPlay()}
$('seek').oninput=()=>{drag=true;$('when').textContent=stamp(+$('seek').value)+' / '+stamp(total)};
$('seek').onchange=()=>{let t=+$('seek').value;drag=false;setLoop(false);let i=pages.findIndex(p=>p.base+p.ms>t);if(i<0)i=pages.length-1;play(i,Math.min(pages[i].ms-25,t-pages[i].base),'all')};
$('speed').onchange=()=>{if(job.clip)movie.playbackRate=rate();else voxwave.speed(rate())};$('task').onclick=()=>{if(job.busy)voxwave.cancel();else{let err=voxwave.resumeJob();if(err)toast(err)}poll()};$('pages').ontouchmove=()=>manual=Date.now()+3200;
const init=JSON.parse(voxwave.init());
if(init.appName)document.title=init.appName;
modelInfo=JSON.parse(voxwave.modelStatus());
names.forEach(name=>$('voice').add(new Option(name,name)));$('voice').selectedIndex=init.voice||0;
const pickers=bindPickers();
const readingStyles=bindReadingStyles();
$('draft').value=init.draft||'';$('draft').oninput=()=>{$('clear').textContent='清空';changed()};marks=init.marks!==false;mark(false);changed();poll();show(!!init.active);
if(job.clip){selectedClip=job.clip;chooseSource(true)}
if(voxwave.startInClips?.())openClips();
setInterval(()=>{
 if(!$('clips').hidden)refreshClips();
 const wasBusy=job.busy;
 if(job.busy||pages.length<job.ready)poll();
 if($('reader').hidden&&(modelInfo.download.active||modelInfo.loading||(wasBusy||modelInfo.busy)&&!job.busy||modelInfo.loaded&&!job.busy))refreshModel();
},500);
