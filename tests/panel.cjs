const assert = require("node:assert/strict");
const fs = require("node:fs");
const {JSDOM} = require("jsdom");
const {test} = require("node:test");

async function render(data) {
  const {window} = new JSDOM("<body></body>", {runScripts:"outside-only"});
  window.eval(fs.readFileSync("custom_components/kids_phone/panel.js","utf8"));
  const panel = window.document.createElement("kids-phone-panel");
  const calls = [];
  panel.hass = {callWS:async ({op,args})=>{
    if (op==="read")return data;
    calls.push([op,JSON.parse(JSON.stringify(args))]);
    return {};
  }};
  await new Promise(setImmediate);
  const root = panel.shadowRoot;
  const find = (tag,text)=>Array.from(root.querySelectorAll(tag)).find(e=>e.textContent.trim().startsWith(text));
  const click = async text=>find("button",text).onclick();
  const input = text=>find("label",text).querySelector("select,input");
  return {calls,click,input,root};
}

test("first administrator can claim household",async()=>{
  const {calls,click}=await render({setup:true});
  await click("Designate me");
  assert.equal(calls[0][0],"claim");
});

test("edit and clear child overrides without replacing unrelated settings",async()=>{
  const {calls,click,input,root}=await render({
    revision:7,rights:["manage","contacts","profiles"],permissions:{},family:[],devices:{},
    profiles:{Primary:{school:{zone:""},zones:[],weekday:60,weekend:90,onlineMinutes:15,offlineMinutes:15,apps:{},dns:"example.org"}},
    children:{Demo:{profile:"Primary",numbers:[],overrides:{weekday:12,media:{links:false}}}}
  });
  assert.equal(root.querySelector("#error").textContent,"");
  input("Weekday minutes").value="";
  input("Offline parent minutes").value="10";
  input("Android package").value="org.example.music";
  await click("Add app");
  assert.equal(input("org.example.music").value,"hide");
  input("org.example.music").value="allow";
  await click("Save child");
  assert.deepEqual(calls[0],["child",{name:"Demo",profile:"Primary",numbers:[],expectedRevision:7,
    overrides:{offlineMinutes:10,media:{links:false},apps:{"org.example.music":"allow"}}}]);
});

test("show separate policy, agent and companion health",async()=>{
  const device={child:"Test",confirmed:true,last:1,staleMinutes:30,freshness:"stale",
    status:{revision:4,kiosk:false},companionHealth:{tracker:{status:"recent"},sensors:[{status:"stale"}]}};
  const {root}=await render({rights:["location"],devices:{one:device},revision:5,children:{}});
  const content=root.textContent;
  assert.match(content,/Agent report · stale/);
  assert.match(content,/Companion tracker · recent/);
  assert.match(content,/Requested policy 5 · saved on device 4/);
  assert.match(content,/kiosk locked no/);
  assert.doesNotMatch(content,/Save tracker link/);
});

test("extra time is capped and needs both permissions",async()=>{
  const data={rights:["manage","unlock"],permissions:{},devices:{phone:{child:"Demo",confirmed:true}},
    profiles:{},children:{},requests:{one:{kind:"time",device:"phone",minutes:15,state:"pending",until:1800000000}}};
  const {calls,click,input,root}=await render(data);
  assert.match(root.textContent,/Demo requests extra time/);
  input("Minutes").value=16;
  await click("Approve");
  assert.equal(calls.length,0);
  input("Minutes").value=7;
  await click("Approve");
  assert.deepEqual(calls,[["decision",{id:"one",minutes:7,approve:true}]]);
  for(const right of data.rights){
    const limited=await render({...data,rights:[right]});
    assert.doesNotMatch(limited.root.textContent,/Demo requests extra time/);
  }
});

test("restore inherited requests while keeping child caps",async()=>{
  const {calls,click,input}=await render({
    revision:5,rights:["manage","profiles"],permissions:{},devices:{},
    profiles:{Primary:{school:{zone:""},apps:{},dns:"example.org"}},
    children:{Demo:{profile:"Primary",overrides:{requests:{time:{enabled:false,minutes:8}}}}}
  });
  assert.equal(input("Extra time requests").value,"no");
  input("Extra time requests").value="";
  await click("Save child");
  assert.deepEqual(calls[0][1].overrides,{requests:{time:{minutes:8}}});
});

test("event sharing requires explicit opt-in and both rights",async()=>{
  const data={rights:["manage","unlock"],permissions:{},profiles:{},devices:{},children:{},requestEvents:false};
  const {calls,input,click}=await render(data);
  assert.equal(input("Send request events").value,"off");
  assert.equal(calls.length,0);
  input("Send request events").value="on";
  await click("Save event preference");
  assert.deepEqual(calls,[["request_events",{enabled:true}]]);
  const {root}=await render({...data,rights:["manage"]});
  assert.doesNotMatch(root.textContent,/Send request events/);
});

test("app observations distinguish missing, unreported, and old policy",async()=>{
  const phone={child:"Demo",confirmed:true,freshness:"recent",staleMinutes:30,
    requestedApps:{"org.example.reader":"allow","org.example.music":"block","org.example.notes":"hide"},
    status:{revision:6,apps:{"org.example.reader":"missing","org.example.music":"suspended","org.private.other":"failed"}}};
  const data={revision:6,rights:["manage","profiles"],profiles:{},children:{},devices:{phone},permissions:{}};
  const {root}=await render(data);
  assert.match(root.textContent,/Requested · allow · Last observation · Missing/);
  assert.match(root.textContent,/Requested · block · Last observation · Suspended/);
  assert.match(root.textContent,/Requested · hide · Last observation · Unreported/);
  assert.doesNotMatch(root.textContent,/org.private.other/);
  const stale=await render({...data,revision:7});
  assert.match(stale.root.textContent,/Earlier observations are hidden/);
  assert.doesNotMatch(stale.root.textContent,/Last observation · (Suspended|Missing)/);
  for(const right of data.rights){
    const limited=await render({...data,rights:[right]});
    assert.doesNotMatch(limited.root.textContent,/org.example.music|Configured apps/);
  }
});

test("app editor explains platform restrictions and installation",async()=>{
  const {root}=await render({rights:["profiles"],devices:{},children:{},
    profiles:{Primary:{school:{zone:""},apps:{},dns:"example.org"}}});
  assert.match(root.textContent,/Block suspends eligible installed/);
  assert.match(root.textContent,/Ordinary installations control shortcuts only/);
  assert.match(root.textContent,/open Google Play/);
});
