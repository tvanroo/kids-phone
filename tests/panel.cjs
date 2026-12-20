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
