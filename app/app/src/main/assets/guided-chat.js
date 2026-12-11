'use strict';
const LolaGuided = (function guidedFactory(){
  const locales=['ms','en','zh'];
  const scopes=['chat','work','daily','layla','bubble'];
  const ui={
    ms:{title:'Apa yang boleh saya bantu?',language:'Bahasa pilihan',status:'Status engine',test:'Uji tanpa GGUF',busy:'Draf sedia ada dikekalkan. Selesaikan atau kosongkan draf dahulu.',note:'Tindakan menyediakan draf; status dan ujian dijalankan secara lokal.',suffix:'Jawab dalam Bahasa Melayu Malaysia.',tasks:{chat:[['Coding','Bantu saya menulis atau menyemak kod: '],['Terangkan','Terangkan topik ini: '],['Carian','Bantu saya merancang carian dan sumber untuk: ']],work:[['Analisis fail','Analisis fail dalam workspace ini: '],['Diagnostik','Cari punca masalah berdasarkan fail workspace: ']],daily:[['Rancang tugas','Bantu saya merancang tugas berikut: ']],layla:[['Tanya Layla','Bantu saya dengan: '],['Ringkaskan','Ringkaskan maklumat berikut: ']],bubble:[['Soalan ringkas','Jawab soalan ini secara ringkas: ']]}},
    en:{title:'How can I help?',language:'Preferred language',status:'Engine status',test:'Test without GGUF',busy:'Existing draft preserved. Finish or clear it first.',note:'Actions prepare drafts; status and tests run locally.',suffix:'Reply in English.',tasks:{chat:[['Coding','Help me write or review code: '],['Explain','Explain this topic: '],['Research','Help plan research and sources for: ']],work:[['Analyse files','Analyse files in this workspace: '],['Diagnostics','Find the root cause using workspace files: ']],daily:[['Plan tasks','Help me plan these tasks: ']],layla:[['Ask Layla','Help me with: '],['Summarise','Summarise the following: ']],bubble:[['Quick question','Answer this question briefly: ']]}},
    zh:{title:'我能如何帮助您？',language:'首选语言',status:'引擎状态',test:'无 GGUF 测试',busy:'已保留现有草稿，请先完成或清空。',note:'操作会准备草稿；状态和测试在本地运行。',suffix:'请使用中文回答。',tasks:{chat:[['编程','帮我编写或审查代码：'],['解释','解释这个主题：'],['研究','帮我规划研究与资料来源：']],work:[['分析文件','分析工作区中的文件：'],['诊断','根据工作区文件找出根本原因：']],daily:[['规划任务','帮我规划以下任务：']],layla:[['询问 Layla','请帮助我：'],['总结','总结以下内容：']],bubble:[['简短提问','简要回答这个问题：']]}}
  };
  const locale=v=>locales.includes(v)?v:'ms';
  const scope=v=>scopes.includes(v)?v:'chat';
  const key=s=>'lola.guided.locale.v1.'+scope(s);
  function get(storage,s){try{return locale(storage.getItem(key(s)))}catch(_){return 'ms'}}
  function set(storage,s,v){try{storage.setItem(key(s),locale(v))}catch(_){}}
  function actions(s,l){const t=ui[locale(l)];return [{label:t.status,command:'/status'},{label:t.test,command:'/test-local'},...t.tasks[scope(s)].map(([label,prompt])=>({label,prompt:t.suffix+'\n'+prompt}))]}
  function insert(input,prompt){if(!input||input.disabled||input.value.trim())return false;input.value=prompt;input.focus();if(input.setSelectionRange)input.setSelectionRange(prompt.length,prompt.length);input.dispatchEvent(new Event('input',{bubbles:true}));return true}
  function render(host,s,storage,onAction){
    const doc=host.ownerDocument,l=get(storage,s),t=ui[l];
    const add=(tag,value,parent=host)=>{const e=doc.createElement(tag);e.textContent=value;parent.appendChild(e);return e};
    host.replaceChildren();add('strong',t.title);const row=add('div','');row.className='guidedRow';row.setAttribute('role','group');row.setAttribute('aria-label',t.language);
    for(const [id,name] of [['ms','Bahasa Malaysia'],['en','English'],['zh','中文']]){const b=add('button',name,row);b.type='button';b.setAttribute('aria-pressed',String(id===l));b.onclick=()=>{set(storage,s,id);render(host,s,storage,onAction)}}
    const list=add('div','');list.className='guidedRow';
    const message=add('small',t.note);message.setAttribute('role','status');
    for(const a of actions(s,l)){const b=add('button',a.label,list);b.type='button';b.onclick=()=>{message.textContent=t.note;if(onAction(a)===false)message.textContent=t.busy}}
  }
  return {get,set,actions,insert,render};
})();
if(typeof module!=='undefined'&&module.exports)module.exports=LolaGuided;
