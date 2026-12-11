const test=require('node:test');
const assert=require('node:assert/strict');
const guided=require('../../main/assets/guided-chat.js');
test('preferences are scope-isolated and default to Malaysia',()=>{
 const m=new Map(),s={getItem:k=>m.get(k),setItem:(k,v)=>m.set(k,v)};
 assert.equal(guided.get(s,'chat'),'ms');guided.set(s,'chat','en');guided.set(s,'work','zh');
 assert.equal(guided.get(s,'chat'),'en');assert.equal(guided.get(s,'work'),'zh');assert.equal(guided.get(s,'bubble'),'ms');
 assert.equal(guided.get({getItem(){throw Error('disabled')}},'chat'),'ms');
});
test('all locales and surfaces preserve exact local command routes',()=>{
 for(const s of ['chat','work','daily','layla','bubble'])for(const l of ['ms','en','zh']){
 const a=guided.actions(s,l);assert.equal(a[0].command,'/status');assert.equal(a[1].command,'/test-local');
 assert.ok(a.slice(2).every(x=>x.prompt&&!x.command));
 }
});
test('draft cannot overwrite existing input or disabled composer',()=>{
 const existing={value:'private draft',disabled:false};assert.equal(guided.insert(existing,'new'),false);assert.equal(existing.value,'private draft');
 assert.equal(guided.insert({value:'',disabled:true},'new'),false);
 let focused=false,dispatched=false;const input={value:'',focus(){focused=true},dispatchEvent(){dispatched=true}};
 assert.equal(guided.insert(input,'prompt'),true);assert.equal(input.value,'prompt');assert.ok(focused&&dispatched);
});
