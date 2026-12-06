import test from "node:test";
import assert from "node:assert/strict";
import {GgufGateway, parseJob, parseResult} from "./worker.mjs";
const SECRET = "a".repeat(40);
const DEVICE_SECRET = "b".repeat(40);
function fixture(online = true) {
  const map = new Map();
  const ws = {sent: [], attachment: null, send(x) {this.sent.push(x)},
    serializeAttachment(x) {this.attachment = x}, deserializeAttachment() {return this.attachment},
    close() {}};
  const state = {getWebSockets: () => online ? [ws] : [],
    blockConcurrencyWhile: fn => fn(),
    storage: {get: async k => map.get(k),
      put: async (k,v) => typeof k === "string" ? map.set(k,v) : Object.entries(k).forEach(([a,b])=>map.set(a,b)),
      delete: async k => map.delete(k), setAlarm: async () => {},
      list: async ({prefix,limit}) => new Map([...map].filter(([k])=>k.startsWith(prefix)).slice(0,limit))}};
  const gateway = new GgufGateway(state, {BOT_SECRET:SECRET,DEVICE_SECRET});
  const request = (path, body, token = SECRET) => gateway.fetch(new Request("https://test.invalid"+path,{
    method:body===undefined?"GET":"POST",headers:{Authorization:"Bearer "+token},
    body:body===undefined?undefined:JSON.stringify(body)}));
  return {gateway,ws,request,map};
}
const job = {job_id:"j1",prompt:"hello"};
const result = {v:1,type:"inference.result",job_id:"j1",provider:"local-gguf",status:"ok",text:"answer"};
test("rejects invalid protocol and bounds",()=>{
  assert.throws(()=>parseJob({...job,job_id:"../bad"}));
  assert.throws(()=>parseJob({...job,prompt:"x".repeat(8001)}));
  assert.throws(()=>parseResult(JSON.stringify({...result,provider:"cloud"})));
  assert.throws(()=>parseResult(JSON.stringify({...result,status:"execute"})));
});
test("separate credentials and offline fail closed",async()=>{
  const {request}=fixture(false);
  assert.equal((await request("/health",undefined,DEVICE_SECRET)).status,401);
  assert.equal((await request("/device",undefined,SECRET)).status,401);
  assert.equal((await request("/jobs",job)).status,503);
});
test("dispatch, deduplicate, busy, verify and retrieve",async()=>{
  const {request,gateway,ws}=fixture();
  assert.equal((await request("/jobs",job)).status,202);
  assert.equal((await request("/jobs",job)).status,200);
  assert.equal(ws.sent.length,1);
  assert.equal((await request("/jobs",{...job,job_id:"j2"})).status,409);
  await gateway.webSocketMessage(ws,JSON.stringify({...result,job_id:"j2"}));
  assert.equal((await (await request("/jobs/j1")).json()).status,"running");
  await gateway.webSocketMessage(ws,JSON.stringify(result));
  const out=await (await request("/jobs/j1")).json();
  assert.equal(out.status,"ok"); assert.equal(out.text,"answer");
  assert.equal((await request("/jobs",{...job,job_id:"j2"})).status,202);
});
test("disconnect marks only dispatched job; expired job not reported as success",async()=>{
  const {request,gateway,ws,map}=fixture();
  await request("/jobs",job);
  const record=map.get("job:j1"); record.deadline=Date.now()-1;
  await gateway.webSocketMessage(ws,JSON.stringify(result));
  assert.equal((await (await request("/jobs/j1")).json()).status,"error");
  await request("/jobs",{...job,job_id:"j2"});
  await gateway.webSocketClose(ws,1000,"closed");
  assert.equal((await (await request("/jobs/j2")).json()).status,"error");
});
