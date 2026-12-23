const assert = require("node:assert/strict");
const fs = require("node:fs");
const {JSDOM} = require("jsdom");
const {test} = require("node:test");

// Keep the deferred controls under test separately from the shipping panel.
const renderRoadmap=data=>render(data,undefined,{},"about:blank",true);
async function render(data,switchPreview,config={},url="about:blank",roadmap=false) {
  const {window} = new JSDOM("<body></body>", {runScripts:"outside-only",pretendToBeVisual:true,url});
  window.eval(fs.readFileSync("custom_components/kids_phone/panel.js","utf8"));
  const panel = window.document.createElement("kids-phone-panel");
  const calls = [];
  if(roadmap)Object.defineProperty(panel,"screenTime",{value:true});
  panel.hass = {config,callWS:async ({op,args})=>{
    if (op==="read")return data;
    calls.push([op,JSON.parse(JSON.stringify(args))]);
    if(op==="preview")return {affected:Object.keys(data.children||{}).filter(n=>data.children[n].profile===args.name)};
    if(op==="switch_preview")return switchPreview;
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
  assert.doesNotMatch(root.textContent,/Weekday minutes|Daily app limit|Extra time requests|Screen time|Automation reward|Usage access/i);
  input("Offline parent minutes").value="10";
  input("Android package").value="org.example.music";
  await click("Add app");
  assert.equal(input("org.example.music").value,"hide");
  input("org.example.music").value="allow";
  await click("Save child");
  assert.deepEqual(calls[0],["child",{name:"Demo",profile:"Primary",numbers:[],expectedRevision:7,
    overrides:{weekday:12,offlineMinutes:10,media:{links:false},apps:{"org.example.music":"allow"}}}]);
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
  const {calls,click,input,root}=await renderRoadmap(data);
  assert.match(root.textContent,/Demo requests extra time/);
  input("Minutes").value=16;
  await click("Approve");
  assert.equal(calls.length,0);
  input("Minutes").value=7;
  await click("Approve");
  assert.deepEqual(calls,[["decision",{id:"one",minutes:7,approve:true}]]);
  for(const right of data.rights){
    const limited=await renderRoadmap({...data,rights:[right]});
    assert.doesNotMatch(limited.root.textContent,/Demo requests extra time/);
  }
});

test("restore inherited requests while keeping child caps",async()=>{
  const {calls,click,input}=await renderRoadmap({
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

function approvalData(){
  return {
    revision:12,rights:["manage","profiles","devices","updates"],permissions:{},
    children:{Demo:{profile:"Primary",overrides:{vpn:"org.example.vpn"}}},
    profiles:{Primary:{school:{zone:""},apps:{},dns:"example.org"}},
    devices:{phone:{child:"Demo",confirmed:true,requestedApps:{
      "org.example.book":"hide","org.example.music":"allow","org.example.blocked":"block",
      "org.kidsphone.agent":"hide","com.android.vending":"hide","com.android.settings":"hide",
      "io.homeassistant.companion.android":"hide","io.homeassistant.companion.android.minimal":"hide",
      "com.google.android.gm":"hide","com.google.android.gm.lite":"hide","org.example.vpn":"hide"
    }}}
  };
}

test("local APK approval requires a confirmed phone and all four rights",async()=>{
  const data=approvalData();
  for(const role of data.rights){
    const {root}=await render({...data,rights:data.rights.filter(x=>x!==role)});
    assert.doesNotMatch(root.textContent,/Approve a local APK/);
  }
  data.devices.phone.confirmed=false;
  assert.doesNotMatch((await render(data)).root.textContent,/Approve a local APK/);
});

test("local APK approval confirms an exact hidden package, version and two digests",async()=>{
  const data=approvalData();
  const {root,input,click,calls}=await render(data);
  const pkg=input("Hidden app"),version=input("Android version code");
  const file=input("APK file SHA-256"),cert=input("Signing certificate SHA-256");
  assert.deepEqual(Array.from(pkg.options,x=>x.value),["","org.example.book"]);
  assert.match(root.textContent,/does not transfer the APK/);
  let review="";
  root.ownerDocument.defaultView.confirm=msg=>{review=msg;return false};
  const submit=()=>click("Approve APK for");
  pkg.value="org.example.book";
  file.value="a".repeat(64);
  cert.value="b".repeat(64);
  for(const bad of ["","0","1.2","1e3","9007199254740992"]){
    version.value=bad;
    await submit();
    assert.equal(review,"");
  }
  version.value="42";
  for(const digest of [file,cert]){
    const good=digest.value;
    for(const bad of ["g".repeat(64),"A".repeat(64),"a".repeat(63)]){
      digest.value=bad;
      await submit();
      assert.equal(review,"");
    }
    digest.value=good;
  }
  await submit();
  assert.match(review,/Demo · phone/);
  assert.match(review,/org.example.book · version code 42/);
  assert.ok(review.includes(file.value)&&review.includes(cert.value));
  assert.equal(calls.length,0);
  root.ownerDocument.defaultView.confirm=()=>true;
  await submit();
  assert.deepEqual(calls,[["apk_approval",{device:"phone",expectedRevision:12,package:"org.example.book",
    version:42,sha256:file.value,signer:cert.value}]]);
});

test("existing APK grant only permits confirmed cancellation, including after rule changes",async()=>{
  const data=approvalData();
  data.devices.phone.apkApproval={id:"d".repeat(32),package:"org.example.book",version:42,sha256:"a".repeat(64),signer:"b".repeat(64),until:1800000000};
  data.devices.phone.requestedApps={};
  const {root,click,calls}=await render(data);
  assert.match(root.textContent,/org.example.book · version code 42/);
  assert.match(root.textContent,/Cancel before submission/);
  assert.match(root.textContent,/shortcut stays hidden/);
  assert.match(root.textContent,/Submission consumes the approval even if installation fails/);
  assert.match(root.textContent,/pending until Android confirms/);
  assert.doesNotMatch(root.textContent,/Approve APK for/);
  root.ownerDocument.defaultView.confirm=()=>false;
  await click("Cancel APK approval");
  assert.equal(calls.length,0);
  root.ownerDocument.defaultView.confirm=()=>true;
  await click("Cancel APK approval");
  assert.deepEqual(calls,[["apk_approval",{device:"phone",expectedRevision:12,cancel:true,id:"d".repeat(32)}]]);
});

test("kiosk safeguards distinguish missing reports, mode and mismatches",async()=>{
  async function view(status, freshness="recent"){
    const phone={confirmed:true,child:"Demo",freshness,staleMinutes:30,
      status:{revision:6,owner:true,managed:true,parent:false,kiosk:true,activityGuard:true,systemGuard:true,...status}};
    const {root}=await render({revision:6,rights:["devices"],devices:{phone},children:{}});
    return root.textContent;
  }
  assert.match(await view({}),/Activity launch guard matched yes · all required system restrictions present yes/);
  assert.match(await view({phoneStateAccess:false}),/Incoming calls may be hidden/);
  assert.match(await view({phoneStateAccess:true}),/Agent Phone permission granted/);
  assert.match(await view({phoneStateAccess:true},"stale"),/Incoming call permission unconfirmed/);
  assert.match(await view({phoneStateAccess:1}),/Incoming call permission unconfirmed/);
  assert.match(await view({dialerReady:false}),/Check calling before handoff/);
  assert.match(await view({dialerReady:true}),/Dialer checks passed/);
  for(const state of [{},{dialerReady:1},{dialerReady:true,revision:5}])
    assert.match(await view(state),/Dialer access unconfirmed/);
  assert.match(await view({dialerReady:true},"stale"),/Dialer access unconfirmed/);
  assert.match(await view({}),/keeps the lock screen and power menu available/);
  assert.match(await view({systemGuard:false}),/all required system restrictions present no/);
  assert.match(await view({activityGuard:1}),/Activity launch guard matched unknown/);
  assert.match(await view({kiosk:false}),/Kids mode · kiosk unlocked/);
  assert.match(await view({activityGuard:false}),/Kiosk safeguards need attention/);
  for(const [status,expected,age] of [
    [{managed:false},/Managed kiosk off/],
    [{owner:false},/Ordinary installation/],
    [{parent:true},/after the parent session ends/],
    [{parent:undefined},/Kiosk safeguard status unknown/],
    [{revision:5},/Waiting for kiosk safeguards/],
    [{},/No recent report/,"stale"],
    [{},/No recent report/,"clock mismatch"]
  ]){
    const content=await view(status,age);
    assert.match(content,expected);
    assert.doesNotMatch(content,/Activity launch guard matched yes/);
  }
});

test("reserved app reports retain the requested choice and explain limits",async()=>{
  const phone={confirmed:true,child:"Demo",freshness:"recent",staleMinutes:30,
    requestedApps:{"com.android.vending":"allow"},status:{revision:6,apps:{"com.android.vending":"reserved"}}};
  const {root}=await render({revision:6,rights:["manage","profiles"],devices:{phone},children:{},
    permissions:{},profiles:{Primary:{school:{zone:""},apps:{},dns:"example.org"}}});
  assert.match(root.textContent,/Requested · allow · Last observation · Reserved for parents/);
  assert.match(root.textContent,/Google Play, other app stores, browsers, Settings, Gmail and Home Assistant Companion/);
});

function platformData(){
  const data=approvalData();
  data.devices.phone.status={agent:10,launcher:12,pairedUpdates:true};
  data.devices.phone.freshness="recent";
  return data;
}

const pairDescriptor={version:13,agentSha256:"a".repeat(64),launcherSha256:"b".repeat(64),signer:"c".repeat(64)};
async function importPair(file,raw,size=raw.length){
  Object.defineProperty(file,"files",{configurable:true,value:[{size,text:async()=>raw}]});
  await file.onchange();
}

test("paired update needs confirmation, complete permissions and both version reports",async()=>{
  const data=platformData();
  for(const role of data.rights){
    const {root}=await render({...data,rights:data.rights.filter(x=>x!==role)});
    assert.doesNotMatch(root.textContent,/Update agent and launcher together/);
  }
  const phone=data.devices.phone;
  phone.confirmed=false;
  assert.doesNotMatch((await render(data)).root.textContent,/Paired update descriptor/);
  phone.confirmed=true;
  phone.status.pairedUpdates=false;
  const unsupported=await render(data);
  assert.match(unsupported.root.textContent,/cannot submit paired updates/);
  assert.doesNotMatch(unsupported.root.textContent,/Paired update descriptor/);
  delete phone.status.pairedUpdates;
  assert.doesNotMatch((await render(data)).root.textContent,/Paired update descriptor/);
  phone.status.pairedUpdates=true;
  phone.status.launcher=false;
  const {root}=await render(data);
  assert.match(root.textContent,/Agent 10 · Launcher unknown/);
  assert.match(root.textContent,/Sync the phone to report both installed/);
  assert.doesNotMatch(root.textContent,/Paired update descriptor/);
});

test("reviewing a local descriptor sends only the approved pair and phone",async()=>{
  const {root,input,calls,click}=await render(platformData());
  const file=input("Paired update descriptor");
  assert.equal(file.type,"file");
  assert.match(root.textContent,/Agent 10 · Launcher 12/);
  await importPair(file,JSON.stringify(pairDescriptor));
  assert.match(root.textContent,/Target version code 13/);
  assert.match(root.textContent,/select both APKs on the phone/);
  assert.equal(calls.length,0);
  let review="";
  root.ownerDocument.defaultView.confirm=msg=>{review=msg;return false};
  await click("Approve paired update");
  assert.equal(calls.length,0);
  assert.match(review,/Demo · phone/);
  for(const value of Object.values(pairDescriptor))assert.ok(review.includes(String(value)));
  root.ownerDocument.defaultView.confirm=()=>true;
  await click("Approve paired update");
  assert.deepEqual(calls,[["platform_approval",{device:"phone",expectedRevision:12,...pairDescriptor}]]);
});

test("invalid, stale or oversized descriptors replace any previous review",async()=>{
  const {root,input,calls}=await render(platformData());
  const file=input("Paired update descriptor");
  const valid=JSON.stringify(pairDescriptor);
  const modified=patch=>JSON.stringify({...pairDescriptor,...patch});
  for(const raw of ["not JSON","null",modified({version:12}),modified({version:11}),
    modified({version:"13"}),modified({version:1.5}),modified({version:2**53}),modified({version:2100000001}),
    modified({unexpected:true}),modified({signer:"a".repeat(63)}),modified({agentSha256:"Z".repeat(64)}),
    modified({launcherSha256:pairDescriptor.agentSha256}),valid.replace("{",'{"version":14,')]){
    await importPair(file,valid);
    assert.match(root.textContent,/Approve paired update/);
    await importPair(file,raw);
    assert.doesNotMatch(root.textContent,/Approve paired update/);
    assert.match(root.textContent,/Invalid update descriptor|newer than both/);
  }
  await importPair(file,valid,4097);
  assert.doesNotMatch(root.textContent,/Approve paired update/);
  assert.equal(calls.length,0);
});

test("pending paired approval can only be cancelled by its exact identifier",async()=>{
  const data=platformData();
  const id="e".repeat(32);
  data.devices.phone.platformApproval={...pairDescriptor,id,revision:12,until:1800000000};
  const {root,click,calls}=await render(data);
  assert.doesNotMatch(root.textContent,/Paired update descriptor|Approve paired update/);
  assert.match(root.textContent,/Approval expires/);
  assert.match(root.textContent,/Target version code 13/);
  root.ownerDocument.defaultView.confirm=()=>false;
  await click("Cancel paired update");
  assert.equal(calls.length,0);
  root.ownerDocument.defaultView.confirm=()=>true;
  await click("Cancel paired update");
  assert.deepEqual(calls,[["platform_approval",{device:"phone",expectedRevision:12,cancel:true,id}]]);
});

test("one installation approval per phone and maximum version code",async()=>{
  const data=platformData();
  const {input,root}=await render(data);
  await importPair(input("Paired update descriptor"),JSON.stringify({...pairDescriptor,version:2100000000}));
  assert.match(root.textContent,/Target version code 2100000000/);
  data.devices.phone.platformApproval={...pairDescriptor,id:"a".repeat(32),until:1800000000};
  const pair=await render(data);
  assert.match(pair.root.textContent,/Only one installation approval/);
  assert.doesNotMatch(pair.root.textContent,/Approve a local APK/);
  delete data.devices.phone.platformApproval;
  data.devices.phone.apkApproval={package:"org.example.book",version:42,sha256:"a".repeat(64),
    signer:"b".repeat(64),id:"b".repeat(32),until:1800000000};
  const single=await render(data);
  assert.match(single.root.textContent,/Cancel APK approval/);
  assert.doesNotMatch(single.root.textContent,/Paired update descriptor/);
});

test("update reporting distinguishes consumption, fresh matches and drift",async()=>{
  const data=platformData();
  const phone=data.devices.phone;
  const text=async()=> (await render(data)).root.textContent;
  assert.match(await text(),/Version mismatch/);
  phone.lastPlatformClaim={version:13,at:1800000000,reported:false};
  phone.status={agent:13,launcher:13};
  assert.match(await text(),/Installation unconfirmed/);
  phone.lastPlatformClaim.reported=true;
  assert.match(await text(),/Both reported codes match/);
  phone.freshness="stale";
  assert.doesNotMatch(await text(),/Both reported codes match/);
  phone.freshness="recent";
  delete phone.status.launcher;
  assert.match(await text(),/Installation unconfirmed/);
  phone.status={agent:12,launcher:12};
  assert.match(await text(),/still report an older version/);
  phone.status={agent:14,launcher:14};
  assert.match(await text(),/Verify the update source/);
  data.rights=[];
  assert.doesNotMatch(await text(),/Last paired approval consumed/);
});

function scheduleData(){
  const profile={school:{zone:"",start:"08:00",end:"15:00"},apps:{},dns:"example.org",
    staleMinutes:30,onlineMinutes:15,offlineMinutes:15,weekday:60,weekend:90,individual:20,
    weekdayStart:"15:00",weekendStart:"08:00",end:"19:30"};
  return {revision:8,rights:["manage","profiles"],permissions:{},devices:{},
    profiles:{Family:profile},children:{}};
}

test("weekly breaks validate times, day overlap and adjacent ranges before preview",async()=>{
  const data=scheduleData();
  const {click,root,calls,input}=await render(data);
  await click("Add break");
  const group=root.querySelector("fieldset");
  assert.equal(input("Break starts").value,"16:00");
  assert.equal(input("Break ends").value,"17:00");
  for(const box of group.querySelectorAll('input[type=checkbox]'))box.checked=false;
  await click("Review changes");
  assert.match(root.textContent,/Select at least one day/);
  input("Tue").checked=true;
  input("Break ends").value="15:30";
  await click("Review changes");
  assert.match(root.textContent,/later end/);
  input("Break ends").value="17:00";
  await click("Add break");
  await click("Review changes");
  assert.match(root.textContent,/cannot overlap/);
  assert.equal(calls.length,0);
  root.ownerDocument.defaultView.confirm=()=>true;
  group.querySelectorAll('input[type=time]')[1].value="16:30";
  root.querySelectorAll("fieldset")[1].querySelector("input[type=time]").value="16:30";
  await click("Review changes");
  assert.equal(calls[0][0],"preview");
  assert.deepEqual(calls[1],["profile",{...calls[0][1],expectedRevision:8}]);
  assert.deepEqual(calls[0][1].settings.breaks,[
    {days:[2],start:"16:00",end:"16:30"},
    {days:[1,2,3,4,5],start:"16:30",end:"17:00"}
  ]);
});

test("child breaks follow the selected profile, copy for edits, clear and restore",async()=>{
  const data=scheduleData();
  const rule={days:[6,7],start:"11:00",end:"12:00"};
  data.profiles.Second={...data.profiles.Family,breaks:[rule]};
  data.children.Demo={profile:"Family",overrides:{}};
  const {root,click,input,calls}=await render(data);
  assert.match(root.textContent,/selected profile has no breaks/);
  const profile=input("Profile");
  profile.value="Second";
  profile.onchange();
  assert.match(root.textContent,/Sat, Sun · 11:00–12:00/);
  const mode=input("Break schedule");
  mode.value="replace";
  mode.onchange();
  assert.equal(input("Break ends").value,"12:00");
  input("Break ends").value="12:30";
  await click("Save child");
  assert.deepEqual(calls[0][1].overrides.breaks,[{...rule,end:"12:30"}]);
  assert.equal(rule.end,"12:00");
  data.children.Demo.overrides={breaks:[rule],weekday:20};
  const edited=await render(data);
  await edited.click("Remove break");
  await edited.click("Save child");
  assert.deepEqual(edited.calls[0][1].overrides,{breaks:[],weekday:20});
  const restore=edited.input("Break schedule");
  restore.value="inherit";
  restore.onchange();
  await edited.click("Save child");
  assert.deepEqual(edited.calls[1][1].overrides,{weekday:20});
});

test("break rows cap at fourteen and permit coincident hours on different days",async()=>{
  const data=scheduleData();
  data.profiles.Family.breaks=Array.from({length:14},(_,i)=>({
    days:[1+i%7],start:i<7?"16:00":"17:00",end:i<7?"17:00":"18:00"
  }));
  const {root,click,calls}=await render(data);
  await click("Add break");
  assert.equal(root.querySelectorAll("fieldset").length,14);
  assert.match(root.textContent,/at most 14/);
  root.ownerDocument.defaultView.confirm=()=>false;
  await click("Review changes");
  assert.deepEqual(calls[0][1].settings.breaks,data.profiles.Family.breaks);
});

test("break support warning requires a configured schedule on a confirmed phone",async()=>{
  const phone={child:"Demo",confirmed:true,breaksConfigured:true};
  const data={revision:5,rights:["devices"],devices:{one:phone},children:{}};
  const warning=/phone has not reported support/;
  assert.match((await render(data)).root.textContent,warning);
  phone.status={scheduleBreaks:true};
  assert.doesNotMatch((await render(data)).root.textContent,warning);
  phone.status.scheduleBreaks=false;
  assert.match((await render(data)).root.textContent,warning);
  phone.breaksConfigured=false;
  assert.doesNotMatch((await render(data)).root.textContent,warning);
  phone.breaksConfigured=true;
  phone.confirmed=false;
  assert.doesNotMatch((await render(data)).root.textContent,warning);
});

test("exception support is separate from weekly break support",async()=>{
  const phone={child:"Demo",confirmed:true,scheduleRequestsConfigured:true,status:{scheduleBreaks:true}};
  const data={revision:5,rights:["devices"],devices:{one:phone},children:{}};
  const warning=/not reported support for exceptions/;
  assert.match((await render(data)).root.textContent,warning);
  phone.status.scheduleExceptions=true;
  assert.doesNotMatch((await render(data)).root.textContent,warning);
});

test("school permission is separate from location and enforcement",async()=>{
  const phone={child:"Demo",confirmed:true,schoolConfigured:true,status:{owner:true}};
  const data={rights:["location"],revision:1,devices:{phone},children:{}};
  assert.match((await render(data)).root.textContent,/Agent location permission unknown/);
  phone.status.schoolAccess=false;
  assert.match((await render(data)).root.textContent,/Agent location permission missing/);
  phone.status.schoolAccess=true;
  assert.match((await render(data)).root.textContent,/does not confirm a fresh location/);
  data.rights=["unlock"];
  assert.doesNotMatch((await render(data)).root.textContent,/Agent location permission/);
});

function exceptionData(){
  const data=scheduleData();
  data.rights.push("unlock");
  data.profiles.Family.requests={
    time:{enabled:true,minutes:15,expires:20,cooldown:10},
    schedule:{enabled:false,minutes:15,expires:30,cooldown:30}
  };
  data.children.Demo={profile:"Family",overrides:{requests:{schedule:{enabled:true}}}};
  data.devices.phone12345678={child:"Demo",confirmed:true};
  data.requests={one:{state:"pending",kind:"schedule",device:"phone12345678",
    scope:"early",minutes:15,revision:8,until:1800000000}};
  return data;
}

test("schedule decisions require all three permissions and a bounded duration",async()=>{
  const data=exceptionData();
  for(const missing of data.rights){
    const limited=await render({...data,rights:data.rights.filter(right=>right!==missing)});
    assert.doesNotMatch(limited.root.textContent,/requests a schedule exception|Approve exception/);
  }
  const {root,input,click,calls}=await render(data);
  assert.match(root.textContent,/Demo requests a schedule exception · 12345678/);
  assert.match(root.textContent,/Before opening · weekdays until 15:00 · weekends until 08:00/);
  assert.match(root.textContent,/School restrictions and all other breaks still apply/);
  assert.match(root.textContent,/A policy change cancels it on sync. Offline, it expires locally/);
  assert.equal(input("Exception minutes").value,"15");
  for(const invalid of ["","0","1.5","16"]){
    input("Exception minutes").value=invalid;
    await click("Approve exception");
    assert.equal(calls.length,0);
  }
  input("Exception minutes").value="7";
  await click("Approve exception");
  assert.deepEqual(calls,[["decision",{id:"one",minutes:7,approve:true}]]);
});

test("schedule decisions identify the child's effective bedtime and numbered weekly break",async()=>{
  const data=exceptionData();
  const request=data.requests.one;
  request.scope="late";
  data.children.Demo.overrides.end="20:15";
  const bedtime=await render(data);
  assert.match(bedtime.root.textContent,/Bedtime · from 20:15 until midnight/);
  bedtime.input("Exception minutes").value="";
  await bedtime.click("Decline exception");
  assert.deepEqual(bedtime.calls,[["decision",{id:"one",approve:false}]]);
  data.profiles.Family.breaks=[{days:[2],start:"12:30",end:"13:30"}];
  data.children.Demo.overrides.breaks=[{days:[1,7],start:"16:15",end:"17:15"}];
  request.scope="break:0";
  assert.match((await render(data)).root.textContent,/Weekly break 1 · Mon, Sun · 16:15–17:15/);
  delete data.children.Demo.overrides.breaks;
  assert.match((await render(data)).root.textContent,/Weekly break 1 · Tue · 12:30–13:30/);
  for(const invalid of [{scope:"break:1"},{scope:"break:14"},{scope:"school"},{revision:7},{minutes:61}]){
    const view=await render({...data,requests:{one:{...request,...invalid}}});
    assert.match(view.root.textContent,/schedule could not be verified/);
    assert.doesNotMatch(view.root.textContent,/Approve exception|Approve$/);
  }
});

test("profile schedule settings validate before preview and preserve extra time",async()=>{
  const data=exceptionData();
  const {root,input,click,calls}=await render(data);
  root.ownerDocument.defaultView.confirm=()=>true;
  assert.equal(input("Allow schedule requests").value,"no");
  input("Allow schedule requests").value="yes";
  input("Schedule request expires").value=45;
  input("Wait after declining a schedule").value=25;
  for(const invalid of ["","0","61"]){
    input("Maximum exception minutes").value=invalid;
    await click("Review changes");
    assert.equal(calls.length,0);
  }
  input("Maximum exception minutes").value=60;
  await click("Review changes");
  assert.equal(calls[0][0],"preview");
  assert.deepEqual(calls[0][1].settings.requests,{
    schedule:{enabled:true,minutes:60,expires:45,cooldown:25}
  });
  assert.deepEqual(calls[1],["profile",{...calls[0][1],expectedRevision:8}]);
});

test("schedule inheritance changes only the child enable flag",async()=>{
  const data=exceptionData();
  const requests=data.children.Demo.overrides.requests;
  requests.schedule.minutes=11;
  requests.time={enabled:false};
  const {input,click,calls}=await render(data);
  assert.equal(input("Schedule requests").value,"yes");
  for(const value of ["no","","yes"]){
    input("Schedule requests").value=value;
    await click("Save child");
    assert.deepEqual(calls.at(-1)[1].overrides.requests,{
      time:{enabled:false},schedule:value===""?{minutes:11}:{minutes:11,enabled:value==="yes"}
    });
  }
});

test("a pending or rejected save cannot show a previous success",async()=>{
  const {root,click}=await render({
    revision:7,rights:["manage","contacts","profiles"],permissions:{},family:[],devices:{},
    profiles:{Primary:{school:{zone:""},zones:[],weekday:60,weekend:90,onlineMinutes:15,offlineMinutes:15,apps:{},dns:"example.org"}},
    children:{Demo:{profile:"Primary",numbers:[],overrides:{}}}
  });
  await click("Save child");
  assert.match(root.textContent,/Saved in Home Assistant/);
  let rejectSave;
  root.host.hass={callWS:()=>new Promise((_,reject)=>{rejectSave=reject})};
  const pending=click("Save child");
  assert.equal(typeof rejectSave,"function");
  assert.doesNotMatch(root.textContent,/Saved in Home Assistant/);
  rejectSave(new Error("declined"));
  await pending;
  assert.match(root.querySelector("#error").textContent,/could not be confirmed/);
  assert.doesNotMatch(root.textContent,/Saved in Home Assistant/);
});

test("alarm capability distinguishes unavailable, stale and ordinary devices",async()=>{
  const phone={child:"Demo",confirmed:true,freshness:"recent",status:{owner:true,exactAlarms:false}};
  const data={revision:1,rights:["devices"],devices:{one:phone},children:{}};
  const message=async()=> (await render(data)).root.textContent;
  assert.match(await message(),/Alarms & reminders unavailable.*Temporary apps and schedule exceptions/);
  phone.status.exactAlarms=true;
  assert.match(await message(),/Alarms & reminders available/);
  phone.freshness="stale";
  assert.match(await message(),/Alarms & reminders status unknown/);
  phone.freshness="recent";
  delete phone.status.exactAlarms;
  assert.match(await message(),/Alarms & reminders status unknown/);
  phone.status.owner=false;
  assert.doesNotMatch(await message(),/Alarms & reminders/);
});

test("a recovered kiosk still warns the parent about a reported interruption",async()=>{
  const status={owner:true,kiosk:true,managed:true,parent:false,lockInterrupted:true,revision:1};
  const phone={child:"Demo",confirmed:true,freshness:"recent",status};
  const data={revision:1,rights:["devices"],devices:{one:phone},children:{}};
  assert.match((await render(data)).root.textContent,/Kiosk lock was interrupted/);
  status.lockInterrupted=false;
  assert.doesNotMatch((await render(data)).root.textContent,/Kiosk lock was interrupted/);
});

function contactData(){
  const data=exceptionData();
  data.rights.push("contacts");
  data.family=[];
  data.children.Demo.numbers=[];
  data.profiles.Family.requests.contact={enabled:true,minutes:15,expires:30,cooldown:30};
  data.requests.one={state:"pending",kind:"contact",device:"phone12345678",
    number:"+1"+"2025550100",minutes:15,revision:8,until:1800000000};
  return data;
}

test("only designated parents can see and decide temporary texting for the requesting phone",async()=>{
  const data=contactData();
  for(const missing of data.rights){
    const limited=await render({...data,rights:data.rights.filter(right=>right!==missing)});
    assert.ok(!limited.root.textContent.includes(data.requests.one.number));
    assert.doesNotMatch(limited.root.textContent,/Approve temporary texting|Decline contact request/);
  }
  const {root,input,click,calls}=await render(data);
  assert.match(root.textContent,/Demo requests temporary texting · 12345678/);
  assert.ok(root.textContent.includes(data.requests.one.number));
  assert.match(root.textContent,/Earlier messages stay hidden/);
  assert.equal(input("Contact minutes").value,"15");
  assert.equal(calls.length,0);
  for(const invalid of ["","0","1.5","16"]){
    input("Contact minutes").value=invalid;
    await click("Approve temporary texting");
    assert.equal(calls.length,0);
  }
  input("Contact minutes").value=7;
  await click("Approve temporary texting");
  assert.deepEqual(calls,[["decision",{id:"one",minutes:7,approve:true}]]);
  const decline=await render(data);
  await decline.click("Decline contact request");
  assert.deepEqual(decline.calls,[["decision",{id:"one",approve:false}]]);
});

test("stale or malformed contact requests cannot be approved or expose numbers",async()=>{
  const data=contactData();
  for(const invalid of [{number:"*123#"}, {number:"+"}, {revision:7}, {minutes:61}, {minutes:0}, {state:"approved"}]){
    const one={...data.requests.one,...invalid};
    const {root}=await render({...data,requests:{one}});
    assert.doesNotMatch(root.textContent,/Approve temporary texting/);
    if(one.number.length>1)assert.ok(!root.textContent.includes(one.number));
  }
  data.devices.phone12345678.confirmed=false;
  assert.ok(!(await render(data)).root.textContent.includes(data.requests.one.number));
});

test("contact settings support bounded profile defaults, inheritance and support warnings",async()=>{
  const data=contactData();
  const phone=data.devices.phone12345678;
  phone.contactRequestsConfigured=true;
  const {root,input,click,calls}=await render(data);
  assert.match(root.textContent,/Contact requests are enabled/);
  phone.status={contactRequests:true};
  assert.doesNotMatch((await render(data)).root.textContent,/Contact requests are enabled/);
  root.ownerDocument.defaultView.confirm=()=>true;
  input("Allow contact requests").value="no";
  input("Maximum contact minutes").value=61;
  await click("Review changes");
  assert.equal(calls.length,0);
  input("Maximum contact minutes").value=20;
  await click("Review changes");
  assert.deepEqual(calls[0][1].settings.requests.contact,{enabled:false,minutes:20,expires:30,cooldown:30});
  data.children.Demo.overrides.requests.contact={enabled:false,minutes:10};
  const child=await render(data);
  assert.equal(child.input("Contact requests").value,"no");
  child.input("Contact requests").value="";
  await child.click("Save child");
  assert.deepEqual(child.calls[0][1].overrides.requests,{contact:{minutes:10},schedule:{enabled:true}});
});

function appRequestData(){
  const data=exceptionData();
  data.profiles.Family.requests.app={enabled:true,minutes:15,expires:30,cooldown:30};
  data.profiles.Family.apps={"org.example.reader":"ask"};
  data.devices.phone12345678.requestedApps={...data.profiles.Family.apps};
  data.requests.one={state:"pending",kind:"app",device:"phone12345678",
    package:"org.example.reader",minutes:15,revision:8,until:1800000000};
  return data;
}

test("temporary app access requires an eligible package, current revision and all permissions",async()=>{
  const data=appRequestData();
  for(const missing of data.rights){
    const limited=await render({...data,rights:data.rights.filter(right=>right!==missing)});
    assert.doesNotMatch(limited.root.textContent,/requests temporary app access|Approve temporary app access|Decline app request/);
  }
  for(const invalid of [{package:"org.example.other"},{revision:7},{minutes:61},{state:"approved"}]){
    const {root}=await render({...data,requests:{one:{...data.requests.one,...invalid}}});
    assert.doesNotMatch(root.textContent,/Approve temporary app access/);
  }
  const {root,input,click,calls}=await render(data);
  assert.match(root.textContent,/Demo requests temporary app access · 12345678org.example.reader/);
  for(const invalid of ["","0","1.5","16"]){
    input("App minutes").value=invalid;
    await click("Approve temporary app access");
    assert.equal(calls.length,0);
  }
  input("App minutes").value=7;
  await click("Approve temporary app access");
  assert.deepEqual(calls,[["decision",{id:"one",minutes:7,approve:true}]]);
  const decline=await render(data);
  await decline.click("Decline app request");
  assert.deepEqual(decline.calls,[["decision",{id:"one",approve:false}]]);
  for(const mode of ["hide","block","allow"]){
    data.devices.phone12345678.requestedApps["org.example.reader"]=mode;
    assert.doesNotMatch((await render(data)).root.textContent,/Approve temporary app access/);
  }
});

test("app settings preserve explicit Ask a parent mode, profile limits and child overrides",async()=>{
  const data=appRequestData();
  const phone=data.devices.phone12345678;
  phone.appRequestsConfigured=true;
  const {root,input,click,calls}=await render(data);
  assert.match(root.textContent,/App requests are enabled/);
  phone.status={appRequests:true};
  assert.doesNotMatch((await render(data)).root.textContent,/App requests are enabled/);
  root.ownerDocument.defaultView.confirm=()=>true;
  input("Allow app requests").value="no";
  input("Maximum app minutes").value=61;
  await click("Review changes");
  assert.equal(calls.length,0);
  input("Maximum app minutes").value=20;
  await click("Review changes");
  assert.deepEqual(calls[0][1].settings.requests.app,{enabled:false,minutes:20,expires:30,cooldown:30});
  assert.deepEqual(calls[0][1].settings.apps,{"org.example.reader":"ask"});
  data.children.Demo.overrides.requests.app={enabled:false,minutes:10};
  const child=await render(data);
  assert.equal(child.input("App requests").value,"no");
  child.input("App requests").value="";
  await child.click("Save child");
  assert.deepEqual(child.calls[0][1].overrides.requests,{app:{minutes:10},schedule:{enabled:true}});
});

function installRequestData(){
  const data=appRequestData();
  data.rights.push("updates","devices");
  data.profiles.Family.requests.install={enabled:true,minutes:15,expires:30,cooldown:30};
  data.profiles.Family.apps={"org.example.reader":"install"};
  const phone=data.devices.phone12345678;
  phone.requestedApps={...data.profiles.Family.apps};
  phone.installRequestsConfigured=true;
  phone.freshness="recent";
  phone.status={revision:8,installRequests:true,apps:{"org.example.reader":"missing"}};
  data.requests.one.kind="install";
  data.requests.one.until=Math.floor(Date.now()/1000)+900;
  return data;
}

test("installation handoff needs all rights, a reportable missing package and current support",async()=>{
  const data=installRequestData();
  for(const missing of data.rights){
    const limited=await render({...data,rights:data.rights.filter(right=>right!==missing)});
    assert.doesNotMatch(limited.root.textContent,/requests installation|Approve installation handoff|Decline installation request/);
  }
  for(const patch of [{revision:7},{installRequests:false},{apps:{}},{apps:{"org.example.reader":"hidden"}}]){
    const bad=installRequestData();
    Object.assign(bad.devices.phone12345678.status,patch);
    assert.doesNotMatch((await render(bad)).root.textContent,/Approve installation handoff/);
  }
  for(const patch of [{revision:7},{minutes:61},{package:"org.example.other"},{state:"denied"}]){
    const bad=installRequestData();
    Object.assign(bad.requests.one,patch);
    assert.doesNotMatch((await render(bad)).root.textContent,/Approve installation handoff/);
  }
  for(const mode of ["block","allow","hide","ask"]){
    const bad=installRequestData();
    bad.devices.phone12345678.requestedApps["org.example.reader"]=mode;
    assert.doesNotMatch((await render(bad)).root.textContent,/Approve installation handoff/);
  }
  const phone=data.devices.phone12345678;
  for(let i=0;i<40;i++)phone.requestedApps["org.example.book"+i]="hide";
  assert.doesNotMatch((await render(data)).root.textContent,/Approve installation handoff/);
});

test("installation decisions only start a handoff and remain separate from local APK approval",async()=>{
  const data=installRequestData();
  const {root,input,click,calls}=await render(data);
  assert.match(root.textContent,/Demo requests installation · 12345678org.example.reader/);
  assert.match(root.textContent,/does not install the app, authorize an APK/);
  assert.doesNotMatch(root.textContent,/Approve APK for/);
  for(const invalid of ["","0","1.5","16"]){
    input("Handoff minutes").value=invalid;
    await click("Approve installation handoff");
    assert.equal(calls.length,0);
  }
  input("Handoff minutes").value=7;
  await click("Approve installation handoff");
  assert.deepEqual(calls,[["decision",{id:"one",minutes:7,approve:true}]]);
  const declined=await render(data);
  await declined.click("Decline installation request");
  assert.deepEqual(declined.calls,[["decision",{id:"one",approve:false}]]);
  data.requests.one.state="approved";
  const handoff=await render(data);
  assert.deepEqual(Array.from(handoff.input("Hidden app").options,x=>x.value),["","org.example.reader"]);
  const approved=handoff.root.textContent;
  handoff.input("Hidden app").value="org.example.reader";
  handoff.input("APK file SHA-256").value="a".repeat(64);
  handoff.input("Signing certificate SHA-256").value="b".repeat(64);
  handoff.input("Android version code").value="42";
  handoff.root.ownerDocument.defaultView.confirm=()=>true;
  await handoff.click("Approve APK for");
  assert.equal(handoff.calls[0][1].expectedHandoff,"one");
  for(const patch of [{revision:7},{device:"other"},{package:"org.example.other"},{until:1}]){
    const invalid=await render({...data,requests:{one:{...data.requests.one,...patch}}});
    assert.doesNotMatch(invalid.root.textContent,/Approve APK for/);
  }
  const limited=await render({...data,rights:data.rights.filter(r=>r!=="unlock")});
  assert.doesNotMatch(limited.root.textContent,/Approve APK for|Installation handoff ·/);
  assert.match(approved,/Demo · Installation handoff · 12345678/);
  assert.match(approved,/separately approve the exact file/);
  assert.doesNotMatch(approved,/Approve installation handoff|Decline installation request|Present and hidden/);
  const phone=data.devices.phone12345678;
  phone.status.apps["org.example.reader"]="hidden";
  const hidden=(await render(data)).root.textContent;
  assert.match(hidden,/Last phone report · Present and hidden/);
  assert.doesNotMatch(hidden,/separately approve the exact file/);
  phone.freshness="stale";
  assert.match((await render(data)).root.textContent,/Last phone report · Unknown/);
});

test("installation settings preserve catalog mode and respect profile and child limits",async()=>{
  const data=installRequestData();
  data.devices.phone12345678.status.installRequests=false;
  const {root,input,click,calls}=await render(data);
  assert.match(root.textContent,/Installation requests are enabled/);
  root.ownerDocument.defaultView.confirm=()=>true;
  input("Allow installation requests").value="no";
  input("Maximum handoff minutes").value=61;
  await click("Review changes");
  assert.equal(calls.length,0);
  input("Maximum handoff minutes").value=20;
  await click("Review changes");
  assert.deepEqual(calls[0][1].settings.requests.install,{enabled:false,minutes:20,expires:30,cooldown:30});
  assert.deepEqual(calls[0][1].settings.apps,{"org.example.reader":"install"});
  data.children.Demo.overrides.requests.install={enabled:false,minutes:10};
  const child=await render(data);
  assert.equal(child.input("Installation requests").value,"no");
  child.input("Installation requests").value="";
  await child.click("Save child");
  assert.deepEqual(child.calls[0][1].overrides.requests,{install:{minutes:10},schedule:{enabled:true}});
});

test("network settings distinguish policy drift, no VPN and stale observations",async()=>{
  const data=exceptionData(),phone=data.devices.phone12345678;
  phone.freshness="recent";
  phone.vpnRequested=false;
  phone.status={revision:8,owner:true,dns:true,vpn:false,vpnConfigured:false,networkJournal:true};
  const text=async()=>(await render(data)).root.textContent;
  assert.match(await text(),/No managed VPN requested · Always-on VPN configured no/);
  assert.doesNotMatch(await text(),/Network settings need attention/);
  phone.status.networkSetupMatches=false;
  assert.match(await text(),/Network settings need attention.*saved network setup.*pause/);
  phone.status.networkSetupMatches=true;
  assert.doesNotMatch(await text(),/Network settings need attention/);
  phone.status.vpnConfigured=true;
  assert.match(await text(),/Network settings need attention.*Review the saved setup/);
  phone.vpnRequested=true;
  assert.match(await text(),/VPN lockdown matched no/);
  phone.status.vpn=true;
  assert.doesNotMatch(await text(),/Network settings need attention/);
  for(const change of [{freshness:"stale"},{freshness:"clock mismatch"},{freshness:"missing"}]){
    Object.assign(phone,change);
    assert.match(await text(),/Network settings unverified/);
    assert.doesNotMatch(await text(),/VPN lockdown matched yes/);
  }
  phone.freshness="recent";
  phone.status.revision=7;
  assert.match(await text(),/Network settings unverified/);
  phone.status.revision=8;
  delete phone.status.vpnConfigured;
  assert.match(await text(),/Network report incomplete/);
  phone.status.dns=false;
  phone.status.networkJournal=false;
  assert.match(await text(),/Network settings need attention.*Check existing DNS/);
  phone.status.owner=false;
  assert.match(await text(),/Ordinary installation cannot enforce DNS/);
});

test("restricted locations cannot be overwritten through redacted controls",async()=>{
  const {root}=await render({
    revision:1,rights:["manage","profiles","contacts","devices","location"],family:[],permissions:{},
    profiles:{Primary:{weekday:30,weekend:45,zoneRestricted:true}},
    children:{Demo:{profile:"Primary",zoneRestricted:true}},
    devices:{pending:{child:"Demo",confirmed:false},other:{child:"Demo",confirmed:true,trackerRestricted:true}}
  });
  assert.equal(root.querySelector("#error").textContent,"");
  assert.match(root.textContent,/Home Assistant access to the configured zones/);
  assert.match(root.textContent,/access to the linked tracker/);
  const buttons=Array.from(root.querySelectorAll("button"),button=>button.textContent);
  for(const label of ["Confirm phone","Pair phone","Add child","Save child","Duplicate","Save tracker link"])
    assert.ok(!buttons.includes(label),label);
});

async function sessionPanel(t) {
  const {window}=new JSDOM("<body></body>",{runScripts:"outside-only",pretendToBeVisual:true});
  t.after(()=>window.close());
  const timers=new Map();
  let seq=0;
  window.setTimeout=(fn,delay)=>{timers.set(++seq,{fn,delay});return seq};
  window.clearTimeout=id=>timers.delete(id);
  window.eval(fs.readFileSync("custom_components/kids_phone/panel.js","utf8"));
  const panel=window.document.createElement("kids-phone-panel");
  window.document.body.append(panel);
  const data={accessStamp:"first",rights:["unlock"],children:{Sample:{profile:"Primary"}},devices:{}};
  panel.hass={user:{id:"first"},callWS:async({op})=>op==="read"?data:{accessStamp:data.accessStamp}};
  await new Promise(setImmediate);
  const visible=()=>panel.shadowRoot.textContent.includes("Sample");
  assert.ok(visible());
  function tick(){
    assert.equal(timers.size,1);
    const [id,timer]=timers.entries().next().value;
    assert.equal(timer.delay,5000);
    timers.delete(id);
    return timer.fn();
  }
  return {panel,visible,tick,timers,window,data};
}

test("access checks preserve active forms and clear stale data on partial permission loss",async t=>{
  const {panel,visible,tick,timers,data}=await sessionPanel(t);
  const main=panel.shadowRoot.querySelector("main");
  const control=main.querySelector("section");
  await tick();
  assert.ok(visible());
  assert.equal(main.querySelector("section"),control);
  data.accessStamp="changed";
  await tick();
  assert.ok(!visible());
  assert.match(main.textContent,/Access changed/);
  assert.equal(timers.size,0);
});

test("a stalled access check times out and a late success cannot restore data",async t=>{
  const {panel,visible,tick,timers}=await sessionPanel(t);
  let finish;
  panel.h.callWS=()=>new Promise(resolve=>finish=resolve);
  const response=tick();
  tick();
  assert.ok(!visible());
  finish({accessStamp:"first"});
  await response;
  assert.ok(!visible());
  assert.equal(timers.size,0);
});

test("switching accounts ignores a late read and disconnect clears the panel",async t=>{
  const {panel,visible,timers,data}=await sessionPanel(t);
  let finish;
  panel.h.callWS=()=>new Promise(resolve=>finish=resolve);
  const previous=panel.refresh();
  panel.hass={user:{id:"second"},callWS:async()=>({...data,children:{}})};
  await new Promise(setImmediate);
  finish(data);
  await previous;
  assert.ok(!visible());
  assert.equal(timers.size,1);
  panel.remove();
  assert.equal(timers.size,0);
  assert.equal(panel.shadowRoot.textContent,"");
});

test("offline and page exit immediately clear protected data",async t=>{
  for(const event of ["offline","pagehide"]){
    const {window,visible,timers}=await sessionPanel(t);
    window.dispatchEvent(new window.Event(event));
    assert.ok(!visible());
    assert.equal(timers.size,0);
  }
});

test("disconnect during refresh blocks late data and retry until reconnected",async t=>{
  const {panel,visible,timers,data}=await sessionPanel(t);
  let finish;
  panel.h.callWS=()=>new Promise(resolve=>finish=resolve);
  const read=panel.refresh();
  panel.hass={...panel.h,connected:false};
  finish(data);
  await read;
  assert.ok(!visible());
  assert.equal(timers.size,0);
  await panel.refresh();
  assert.equal(timers.size,0);
  panel.hass={...panel.h,connected:true,callWS:async()=>data};
  await panel.refresh();
  assert.ok(visible());
});

test("a stalled manual read has a deadline and a working retry",async t=>{
  const {panel,visible,timers,data}=await sessionPanel(t);
  let finish;
  panel.h.callWS=()=>new Promise(resolve=>finish=resolve);
  const request=panel.refresh();
  const [id,timeout]=timers.entries().next().value;
  assert.equal(timeout.delay,10000);
  timers.delete(id);
  timeout.fn();
  assert.ok(!visible());
  panel.h.callWS=async()=>data;
  await panel.shadowRoot.querySelector("button").onclick();
  finish({...data,children:{}});
  await request;
  assert.ok(visible());
  assert.equal(timers.size,1);
});

test("daily app limits require whole minutes and never grant app access",async()=>{
  const data=scheduleData();
  const {click,root,calls,input}=await renderRoadmap(data);
  const name=input("Package for daily limit");
  name.value="org.kidsphone.agent";
  await click("Add daily limit");
  assert.match(root.textContent,/valid Android app package/);
  const pkg="org.example.reader";
  name.value=pkg;
  await click("Add daily limit");
  const minutes=input("Daily minutes · "+pkg);
  assert.equal(minutes.value,"15");
  name.value=pkg;
  await click("Add daily limit");
  assert.match(root.textContent,/existing daily minutes/);
  name.value="";
  for(const invalid of ["","3.5","-1","1441"]){
    minutes.value=invalid;
    await click("Review changes");
    assert.match(root.textContent,/whole minutes/);
    assert.equal(calls.length,0);
  }
  root.ownerDocument.defaultView.confirm=()=>false;
  minutes.value="0";
  await click("Review changes");
  assert.deepEqual(calls[0][1].settings.appMinutes,{[pkg]:0});
  assert.deepEqual(calls[0][1].settings.apps,{});
  await click("Remove limit");
  await click("Review changes");
  assert.deepEqual(calls[1][1].settings.appMinutes,{});
});

test("daily child limits inherit per key and follow profile selection without copying defaults",async()=>{
  const data=scheduleData();
  const pkg="org.example.reader",other="org.example.music";
  data.profiles.Family.appMinutes={[pkg]:20,[other]:5};
  data.profiles.Second={...data.profiles.Family,appMinutes:{[pkg]:0}};
  data.children.Demo={profile:"Family",overrides:{weekday:30,appMinutes:{[other]:3}}};
  const {input,calls,click}=await renderRoadmap(data);
  const minutes=input("Daily minutes · "+pkg);
  assert.equal(minutes.value,"");
  assert.equal(minutes.placeholder,"20");
  const select=input("Profile");
  select.value="Second";
  select.onchange();
  assert.equal(minutes.placeholder,"Shared only");
  minutes.value="1440";
  const override=input("Daily minutes · "+other);
  assert.equal(override.value,"3");
  await click("Inherit limit");
  assert.equal(override.value,"");
  await click("Save child");
  assert.deepEqual(calls[0][1].overrides,{weekday:30,appMinutes:{[pkg]:1440}});
  assert.equal(calls[0][1].profile,"Second");
});

test("daily app capability warning depends on a configured confirmed phone",async()=>{
  const phone={child:"Demo",confirmed:true,appMinutesConfigured:true};
  const data={revision:1,rights:["devices"],devices:{a:phone},children:{}};
  const warning=/support for package-specific limits/;
  assert.match((await renderRoadmap(data)).root.textContent,warning);
  phone.status={appMinutes:true};
  assert.doesNotMatch((await renderRoadmap(data)).root.textContent,warning);
  phone.status.appMinutes=false;
  assert.match((await renderRoadmap(data)).root.textContent,warning);
  phone.confirmed=false;
  assert.doesNotMatch((await renderRoadmap(data)).root.textContent,warning);
});

function pauseData(enabled=false){
  const data=scheduleData();
  data.rights.push("devices");
  data.profiles.Family.apps={"org.example.game":"allow","org.example.video":"ask","org.example.shop":"install",
    "org.example.mail":"block","org.example.notes":"hide","com.android.settings":"allow"};
  data.children.Demo={profile:"Family",overrides:{apps:{"org.example.game":"hide","org.example.art":"allow"}},
    pauseRule:{id:enabled?"b".repeat(32):"",package:enabled?"org.example.art":"*",minutes:15,until:0,next:0,stale:false}};
  return data;
}

test("automation pause uses saved child app rules and explicit bounded authorization",async()=>{
  const {input,click,calls,root}=await render(pauseData());
  assert.match(root.textContent,/Automation pause · Off/);
  const target=input("Pause target"),minutes=input("Pause minutes");
  assert.deepEqual(Array.from(target.options,x=>x.value),["*","org.example.art","org.example.video"]);
  assert.equal(minutes.value,"15");
  assert.equal(target.value,"*");
  assert.equal(root.querySelector("code"),null);
  root.ownerDocument.defaultView.confirm=()=>true;
  for(const value of ["","0","1.5","61"]){
    minutes.value=value;
    await click("Enable automation pause");
  }
  target.value="org.example.video";
  minutes.value="60";
  root.ownerDocument.defaultView.confirm=()=>false;
  await click("Enable automation pause");
  assert.equal(calls.length,0);
  root.ownerDocument.defaultView.confirm=()=>true;
  await click("Enable automation pause");
  assert.deepEqual(calls,[["pause_rule",{child:"Demo",package:"org.example.video",minutes:60,expectedId:"",expectedUntil:0,expectedRevision:8}]]);
});

test("active automation pause can be stopped independently of disabling its rule",async()=>{
  const data=pauseData(true);
  const rule=data.children.Demo.pauseRule;
  rule.until=Math.floor(Date.now()/1000)+900;
  rule.next=rule.until+85500;
  const {click,calls,root}=await render(data);
  assert.match(root.textContent,/Next eligible start/);
  assert.equal(root.querySelector("code").textContent,'action: kids_phone.pause_apps\ndata:\n  rule: "'+rule.id+'"');
  root.ownerDocument.defaultView.confirm=()=>false;
  await click("Stop current pause");
  await click("Disable automation pause");
  assert.equal(calls.length,0);
  root.ownerDocument.defaultView.confirm=()=>true;
  await click("Stop current pause");
  await click("Disable automation pause");
  assert.deepEqual(calls,[["pause_stop",{child:"Demo",expectedId:rule.id,until:rule.until}],
    ["pause_rule",{child:"Demo",expectedId:rule.id,package:"",minutes:0,expectedUntil:rule.until,expectedRevision:8}]]);
});

test("stale pause cannot silently expand to all optional apps",async()=>{
  const data=pauseData(true);
  const rule=data.children.Demo.pauseRule;
  rule.stale=true;
  rule.package="org.example.game";
  const {click,calls,root,input}=await render(data);
  assert.match(root.textContent,/Review required/);
  assert.equal(root.querySelector("code"),null);
  assert.equal(input("Pause target").value,"");
  root.ownerDocument.defaultView.confirm=()=>true;
  await click("Reauthorize automation pause");
  assert.equal(calls.length,0);
  input("Pause target").value="*";
  await click("Reauthorize automation pause");
  assert.deepEqual(calls,[["pause_rule",{child:"Demo",expectedId:rule.id,package:"*",minutes:15,expectedUntil:0,expectedRevision:8}]]);
});

test("automation pause delivery and controls require all three permissions",async()=>{
  const data=pauseData(true);
  const phone=data.devices.a={child:"Demo",confirmed:true,pauseStatus:"reported"};
  for(const right of data.rights){
    const {root}=await render({...data,rights:data.rights.filter(r=>r!==right)});
    assert.doesNotMatch(root.textContent,/Automation pause|kids_phone.pause_apps|Pause target/);
    assert.equal(root.querySelector("#error").textContent,"");
  }
  for(const [status,text] of Object.entries({idle:/No pause requested/,pending:/Waiting for the phone to report this pause/,
    reported:/verify enforcement/,expired:/pause has expired/,clearing:/pause has cleared/,unsupported:/Support unconfirmed/})){
    phone.pauseStatus=status;
    assert.match((await render(data)).root.textContent,text);
  }
});

function rewardData(){
  const data=pauseData();
  data.rights.push("unlock");
  data.children.Demo.rewardRule={id:"",device:"",minutes:5,maxMinutes:10,expires:0,until:0,next:0,stale:false};
  data.devices.first={child:"Demo",confirmed:true,status:{timeReward:true,revision:data.revision}};
  return data;
}

test("reward requires one confirmed capable phone for the selected child and a bounded duration",async()=>{
  const data=rewardData();
  data.devices.second={...data.devices.first};
  data.devices.other={...data.devices.first,child:"Other"};
  data.children.Other={profile:"Family"};
  data.devices.unconfirmed={...data.devices.first,confirmed:false};
  data.devices.stale={...data.devices.first,status:{timeReward:true,revision:data.revision-1}};
  data.devices.old={...data.devices.first,status:{timeReward:false,revision:data.revision}};
  const {root,input,click,calls}=await renderRoadmap(data);
  assert.match(root.textContent,/Automation reward · Off/);
  const phone=input("Reward phone"),minutes=input("Reward minutes");
  assert.deepEqual(Array.from(phone.options,x=>x.value),["first","second"]);
  assert.equal(minutes.value,"5");
  root.ownerDocument.defaultView.confirm=()=>true;
  for(const value of ["","0","1.5","11"]){
    minutes.value=value;
    await click("Arm reward");
  }
  phone.value="second";
  minutes.value="10";
  root.ownerDocument.defaultView.confirm=()=>false;
  await click("Arm reward");
  assert.equal(calls.length,0);
  root.ownerDocument.defaultView.confirm=()=>true;
  await click("Arm reward");
  assert.deepEqual(calls,[["reward_arm",{child:"Demo",device:"second",minutes:10,expectedId:"",expectedRevision:8}]]);
});

test("only an armed reward exposes an action and cancellation binds to the displayed deadline",async()=>{
  const data=rewardData();
  const now=Math.floor(Date.now()/1000);
  const rule=data.children.Demo.rewardRule;
  Object.assign(rule,{id:"c".repeat(32),device:"first",expires:now+60});
  for(const until of [0,now+300]){
    rule.until=until;
    if(until)Object.assign(rule,{expires:now-10,next:now+86000});
    const {root,click,calls}=await renderRoadmap(data);
    assert.equal(root.querySelector("code")?.textContent,until?undefined:'action: kids_phone.grant_reward\ndata:\n  rule: "'+rule.id+'"');
    assert.doesNotMatch(root.textContent,/Arm reward/);
    root.ownerDocument.defaultView.confirm=()=>false;
    await click("Cancel reward");
    assert.equal(calls.length,0);
    root.ownerDocument.defaultView.confirm=()=>true;
    await click("Cancel reward");
    assert.deepEqual(calls,[["reward_cancel",{child:"Demo",expectedId:rule.id,until}]]);
  }
  rule.until=now-1;
  rule.expires=now+60;
  const cooldown=(await renderRoadmap(data)).root.textContent;
  assert.match(cooldown,/Next reward available/);
  assert.doesNotMatch(cooldown,/Arm reward|grant_reward|Cancel reward/);
  rule.next=0;
  for(const stale of [false,true]){
    Object.assign(rule,{stale,until:0,expires:stale?now+60:now-60});
    const {root,click,calls}=await renderRoadmap(data);
    assert.doesNotMatch(root.textContent,/grant_reward|Cancel reward/);
    root.ownerDocument.defaultView.confirm=()=>true;
    await click("Arm reward");
    assert.equal(calls[0][1].expectedId,rule.id);
  }
});

test("reward reports and controls require explicit rights, current policy and phone support",async()=>{
  const data=rewardData();
  const phone=data.devices.first;
  const child=data.children.Demo;
  phone.rewardStatus="reported";
  for(const right of data.rights){
    const {root}=await renderRoadmap({...data,rights:data.rights.filter(r=>r!==right)});
    assert.doesNotMatch(root.textContent,/Automation reward|Arm reward|reported this reward/);
    assert.equal(root.querySelector("#error").textContent,"");
  }
  for(const [status,message] of Object.entries({reported:/reported this reward/,pending:/report this reward/,
    idle:/No active reward/,clearing:/reward has cleared/,unsupported:/check reward support/})){
    phone.rewardStatus=status;
    assert.match((await renderRoadmap(data)).root.textContent,message);
  }
  child.zoneRestricted=true;
  assert.doesNotMatch((await renderRoadmap(data)).root.textContent,/Automation reward|Arm reward/);
  child.zoneRestricted=false;
  phone.status={};
  assert.doesNotMatch((await renderRoadmap(data)).root.textContent,/Arm reward/);
  phone.status={timeReward:true,revision:data.revision};
  child.rewardRule.maxMinutes=0;
  assert.doesNotMatch((await renderRoadmap(data)).root.textContent,/Arm reward/);
});

function switchData(state="off"){
  const data=rewardData();
  data.family=[];
  data.rights.push("updates","contacts","location");
  data.children.Demo.numbers=[];
  data.children.Demo.switchRule={id:state==="off"?"":"a".repeat(32),state,target:state==="off"?"":"School",
    changes:[{field:"dns",before:"example.org",after:"<iframe></iframe>"},
      {field:"requests",before:{time:{minutes:15}},after:{time:{minutes:30}}}],
    revision:8,reviewId:state==="pending"?"b".repeat(32):"",expires:Math.floor(Date.now()/1000)+600,
    automatic:false,targets:["School","Holiday"]};
  return data;
}

test("profile switch needs an effective preview, unchanged selection and parental confirmation",async()=>{
  const data=switchData();
  const {calls,click,input,root}=await render(data,data.children.Demo.switchRule);
  const target=input("Target profile");
  assert.deepEqual(Array.from(target.options,x=>x.value),["School","Holiday"]);
  assert.doesNotMatch(root.textContent,/Arm switch/);
  await click("Preview switch");
  assert.match(root.textContent,/Private DNS host · "example.org" → "<iframe><\/iframe>"/);
  assert.equal(root.querySelector("iframe"),null);
  assert.doesNotMatch(root.textContent,/Requests · time · minutes · 15 → 30/);
  assert.match(root.textContent,/A parent must approve/);
  target.value="Holiday";
  target.onchange();
  assert.doesNotMatch(root.textContent,/Arm switch/);
  await click("Preview switch");
  root.ownerDocument.defaultView.confirm=()=>false;
  await click("Arm switch");
  assert.equal(calls.length,2);
  root.ownerDocument.defaultView.confirm=()=>true;
  await click("Arm switch");
  assert.deepEqual(calls,[["switch_preview",{child:"Demo",target:"School",expectedRevision:8}],
    ["switch_preview",{child:"Demo",target:"Holiday",expectedRevision:8}],
    ["switch_arm",{child:"Demo",target:"Holiday",expectedRevision:8,expectedId:"",expectedAutomatic:false}]]);
});

test("profile switch decisions bind the rule, pending review and policy revision",async()=>{
  for(const state of ["armed","pending"]){
    const data=switchData(state);
    const rule=data.children.Demo.switchRule;
    for(const approve of state==="armed"?[false]:[false,true]){
      const {calls,root,click}=await render(data);
      assert.doesNotMatch(root.textContent,/Preview switch/);
      if(state==="armed"){
        assert.equal(root.querySelector("code").textContent,'action: kids_phone.activate_profile\ndata:\n  rule: "'+rule.id+'"');
        assert.doesNotMatch(root.textContent,/Approve switch/);
      }else{
        assert.equal(root.querySelector("code"),null);
        assert.match(root.textContent,/Pending approval/);
        assert.doesNotMatch(root.textContent,/Requests · time · minutes · 15 → 30/);
      }
      const label=approve?"Approve switch":"Cancel switch";
      root.ownerDocument.defaultView.confirm=()=>false;
      await click(label);
      assert.equal(calls.length,0);
      let prompt;
      root.ownerDocument.defaultView.confirm=text=>{prompt=text;return true};
      await click(label);
      if(approve)assert.match(prompt,/pending package updates across the household/);
      assert.deepEqual(calls,[[approve?"switch_approve":"switch_cancel",
        {child:"Demo",expectedId:rule.id,reviewId:rule.reviewId,expectedRevision:8}]]);
    }
  }
});

test("profile automation controls and phone reports require full access and a visible child",async()=>{
  const data=switchData("applied");
  const phone=data.devices.first;
  phone.switchStatus="reported";
  for(const permission of data.rights){
    const {root}=await render({...data,rights:data.rights.filter(x=>x!==permission)});
    assert.equal(root.querySelector("#error").textContent,"");
    assert.doesNotMatch(root.textContent,/Profile automation|Profile switch ·/);
  }
  data.children.Demo.zoneRestricted=true;
  assert.doesNotMatch((await render(data)).root.textContent,/Profile automation|Profile switch ·/);
  data.children.Demo.zoneRestricted=false;
  assert.match((await render(data)).root.textContent,/Phone reported the saved revision/);
  phone.switchStatus="pending";
  assert.match((await render(data)).root.textContent,/Waiting for the phone to report the new revision/);
  for(const state of ["applied","expired","stale"]){
    data.children.Demo.switchRule.state=state;
    const {root,click,calls}=await render(data,{changes:[],automatic:true});
    assert.doesNotMatch(root.textContent,/activate_profile|Cancel switch|Approve switch/);
    await click("Preview switch");
    assert.match(root.textContent,/Can switch automatically/);
    root.ownerDocument.defaultView.confirm=()=>true;
    await click("Arm switch");
    assert.equal(calls[1][1].expectedId,data.children.Demo.switchRule.id);
    assert.equal(calls[1][1].expectedAutomatic,true);
  }
});

test("restore hold isolates saved policy review until the marker is moved and owner confirms",async()=>{
  const hold={session:"b".repeat(32),revision:8,phones:2,marker:true,
    profiles:{Primary:{apps:{"org.example.book":"allow"},dns:"resolver.example.org"}},
    children:{"<i>Demo</i>":{profile:"Primary",numbers:["+1"+"2025550101"],overrides:{weekday:25}}},
    family:["+1"+"2025550100"]};
  const {root,input,click,calls}=await render({restoreHold:hold,setup:true,recovery:true});
  const main=root.querySelector("main");
  assert.equal(main.querySelector("i"),null);
  for(const text of ["Review restored household","<i>Demo</i>","resolver.example.org",
    "org.example.book · allow",...hold.family,...hold.children["<i>Demo</i>"].numbers,"kids_phone_restore"])
    assert.ok(main.textContent.includes(text));
  assert.doesNotMatch(main.textContent,/Recover full access|Designate me|Save child|Resume household/);
  assert.equal(main.textContent.includes(hold.session),false);
  hold.marker=false;
  await click("Refresh status");
  root.ownerDocument.defaultView.confirm=()=>true;
  await click("Resume household");
  assert.equal(calls.length,0);
  input("I reviewed").checked=true;
  root.ownerDocument.defaultView.confirm=()=>false;
  await click("Resume household");
  assert.equal(calls.length,0);
  let prompt;
  root.ownerDocument.defaultView.confirm=text=>{prompt=text;return true};
  await click("Resume household");
  assert.match(prompt,/sole parent/);
  assert.match(prompt,/separate verification/);
  assert.deepEqual(calls,[["restore_resume",{session:hold.session,expectedRevision:8,confirm:true}]]);
});

test("restore confirmation binds one phone and revision and clears the private input",async()=>{
  const device="a".repeat(24)+"fedc1234";
  const data={rights:["manage"],revision:9,devices:{},permissions:{},children:{},profiles:{},
    restorePhones:{[device]:{child:"Demo",revision:12,expires:Date.now()/1000+100,attempts:0},
      waiting:{child:"Other",revision:0,expires:0,attempts:0}}};
  const {calls,click,input,root}=await render(data);
  const entry=input("Restore code");
  assert.equal(entry.type,"password");
  assert.equal(entry.autocomplete,"off");
  assert.equal(root.querySelectorAll('input[type="password"]').length,1);
  assert.match(root.textContent,/Phones awaiting restore/);
  assert.match(root.textContent,/Phone policy · 12 · Server policy · 9/);
  assert.match(root.textContent,/Waiting for a fresh code/);
  entry.value="bad";
  await click("Confirm restored phone");
  assert.equal(entry.value,"");
  assert.match(root.textContent,/No attempt was used/);
  entry.value="FEDCBA98";
  root.ownerDocument.defaultView.confirm=()=>false;
  await click("Confirm restored phone");
  assert.equal(entry.value,"");
  assert.equal(calls.length,0);
  let message;
  root.ownerDocument.defaultView.confirm=text=>{message=text;return true};
  const original=root.host.h.callWS;
  root.host.h.callWS=async msg=>{
    const result=await original(msg);
    return msg.op==="restore_confirm"?{ok:false,remaining:1}:result;
  };
  entry.value="FEDCBA98";
  await click("Confirm restored phone");
  assert.match(message,/Demo · fedc1234/);
  assert.match(message,/across the household/);
  assert.equal(entry.value,"");
  assert.match(root.textContent,/Attempts left · 1/);
  assert.doesNotMatch(root.textContent,/fedcba98/i);
  assert.deepEqual(calls,[["restore_confirm",{device,code:"fedcba98",expectedRevision:9}]]);
  data.restorePhones[device].expires=0;
  entry.value="FEDCBA98";
  await click("Confirm restored phone");
  assert.match(root.textContent,/Code expired/);
  assert.equal(calls.length,1);
  data.restorePhones[device].expires=Date.now()/1000+100;
  root.host.h.callWS=async msg=>msg.op==="restore_confirm"?{ok:false,remaining:0}:await original(msg);
  entry.value="1234abcd";
  await click("Confirm restored phone");
  assert.ok(entry.disabled);
  assert.match(root.textContent,/Three attempts used/);
  data.restorePhones[device].attempts=3;
  await click("Refresh status");
  assert.match(root.textContent,/Three attempts used/);
  assert.doesNotMatch(root.textContent,/Confirm restored phone/);
  delete data.restorePhones;
  await click("Refresh status");
  assert.doesNotMatch(root.textContent,/Phones awaiting restore|Restore code|Confirm restored phone/);
});

test("verified restore prompts for on-device checks and leaves other held phones visible",async()=>{
  const data={rights:["manage"],revision:10,devices:{},permissions:{},children:{},profiles:{},
    restorePhones:{phone:{child:"Demo",revision:13,expires:Date.now()/1000+100,attempts:0},
      waiting:{child:"Other",revision:0,expires:0,attempts:0}}};
  const {click,input,root}=await render(data);
  root.ownerDocument.defaultView.confirm=()=>true;
  root.host.h.callWS=async ({op})=>{
    if(op==="read")return data;
    assert.equal(op,"restore_confirm");
    delete data.restorePhones.phone;
    return {ok:true};
  };
  input("Restore code").value="1234aaaa";
  await click("Confirm restored phone");
  assert.match(root.textContent,/Restored phone confirmed/);
  assert.match(root.textContent,/Other · waiting/);
  assert.doesNotMatch(root.textContent,/Confirm restored phone/);
});

test("discard requires explicit confirmation and targets only the named restored registration",async()=>{
  const device="a".repeat(24)+"deadbeef";
  const data={rights:["manage"],revision:10,devices:{},permissions:{},children:{},profiles:{},
    restorePhones:{[device]:{child:"Retired",revision:0,expires:0,attempts:0},
      active:{child:"Other",revision:13,expires:Date.now()/1000+100,attempts:0},
      locked:{child:"Locked",revision:12,expires:Date.now()/1000+100,attempts:3}}};
  const {click,root}=await render(data);
  const buttons=()=>[...root.querySelectorAll("button")].filter(b=>b.textContent==="Discard restored registration");
  assert.equal(buttons().length,3);
  let prompt;
  root.ownerDocument.defaultView.confirm=message=>{prompt=message;return false};
  const submitted=[];
  root.host.h.callWS=async ({op,args})=>{
    if(op==="read")return data;
    submitted.push([op,JSON.parse(JSON.stringify(args))]);
    delete data.restorePhones[args.device];
    return {ok:true};
  };
  await click("Discard restored registration");
  assert.match(prompt,/Retired · deadbeef/);
  assert.match(prompt,/permanently blocks future sync/);
  assert.match(prompt,/Restrictions stay on the phone/);
  assert.match(prompt,/cannot pair with a fresh QR/);
  assert.deepEqual(submitted,[]);
  root.ownerDocument.defaultView.confirm=()=>true;
  await click("Discard restored registration");
  assert.deepEqual(submitted,[["restore_discard",{device,expectedRevision:10,confirm:true}]]);
  assert.equal(buttons().length,2);
  assert.doesNotMatch(root.textContent,/Retired · deadbeef/);
  assert.match(root.textContent,/Other · active/);
  assert.match(root.textContent,/Locked · locked/);
  assert.match(root.textContent,/Confirm restored phone/);
});

test("a rollback warning replaces ordinary device controls after a newer phone report",async()=>{
  const device={child:"Demo",confirmed:true,rollbackDetected:true,status:{revision:8}};
  const {root}=await render({rights:["devices"],devices:{phone:device},children:{},revision:9});
  assert.match(root.textContent,/Sync blocked.*reported policy 8.*backup restore/);
  assert.doesNotMatch(root.textContent,/Agent report ·|saved revision matches/);
  assert.match(root.textContent,/Revoke access/);
});

function repairData(state){
  const data=switchData();
  const phone=data.devices.first;
  phone.credentialRepair={state,id:state==="idle"?"":"a".repeat(32),expires:Math.floor(Date.now()/1000)+120,attempts:0};
  return data;
}

test("credential repair requires the server owner projection and a confirmed eligible phone",async()=>{
  for(const change of [
    data=>delete data.devices.first.credentialRepair,
    data=>data.devices.first.confirmed=false,
    data=>data.devices.first.rollbackDetected=true,
    data=>data.children.Demo.zoneRestricted=true,
    data=>data.rights=data.rights.filter(r=>r!=="updates")
  ]){
    const data=repairData("idle");
    change(data);
    const {root}=await render(data);
    assert.doesNotMatch(root.textContent,/Repair phone credential|Create repair QR/);
  }
});

test("one-time repair QR stays transient and cancellation targets the exact attempt",async t=>{
  const data=repairData("idle");
  const {root,click,calls}=await render(data);
  const win=root.ownerDocument.defaultView;
  t.after(()=>win.close());
  assert.match(root.textContent,/Only final confirmation replaces/);
  win.confirm=()=>false;
  await click("Create repair QR");
  assert.equal(calls.length,0);
  let prompt,expire;
  win.confirm=text=>{prompt=text;return true};
  win.setTimeout=(fn,delay)=>{assert.ok(delay>0&&delay<=180000);expire=fn};
  const original=root.host.h.callWS;
  const qr="data:image/png;base64,AA==";
  const expectedId="b".repeat(32);
  root.host.h.callWS=async msg=>{
    const result=await original(msg);
    if(msg.op==="repair_begin"){
      const repair=data.devices.first.credentialRepair;
      repair.state="scan";
      repair.id=expectedId;
      return {qr,id:expectedId,expires:repair.expires};
    }
    return result;
  };
  await click("Create repair QR");
  assert.match(prompt,/Demo · first/);
  assert.deepEqual(calls,[["repair_begin",{device:"first",expectedId:"",expectedRevision:data.revision}]]);
  assert.equal(root.querySelector("img").src,qr);
  assert.match(root.textContent,/Scan repair QR/);
  assert.doesNotMatch(root.textContent,/Create repair QR/);
  expire();
  assert.equal(root.querySelector("img"),null);
  await root.host.refresh();
  assert.match(root.textContent,/Waiting for a scan/);
  assert.equal(root.querySelector("img"),null);
  await click("Cancel repair");
  assert.deepEqual(calls.at(-1),["repair_cancel",{device:"first",expectedId,expectedRevision:data.revision}]);
});

test("repair verification clears input and binds code to the reviewed phone, attempt and revision",async()=>{
  const data=repairData("confirm");
  const {root,input,click,calls}=await render(data);
  const code=input("Repair code");
  const win=root.ownerDocument.defaultView;
  assert.equal(code.type,"password");
  assert.equal(code.autocomplete,"off");
  code.value="short";
  await click("Confirm repair");
  assert.equal(code.value,"");
  assert.match(root.textContent,/No attempt was used/);
  win.confirm=()=>false;
  code.value="ABCDEF01";
  await click("Confirm repair");
  assert.equal(calls.length,0);
  assert.equal(code.value,"");
  let prompt;
  win.confirm=text=>{prompt=text;return true};
  const original=root.host.h.callWS;
  let remaining=2;
  root.host.h.callWS=async msg=>{
    const result=await original(msg);
    if(msg.op==="repair_confirm"){
      if(!remaining)data.devices.first.credentialRepair.state="idle";
      return {ok:false,remaining:remaining--};
    }
    return result;
  };
  for(let i=2;i>=0;i--){
    code.value="ABCDEF01";
    await click("Confirm repair");
    assert.equal(code.value,"");
    assert.doesNotMatch(root.textContent,/abcdef01/i);
    if(i)assert.match(root.textContent,new RegExp("Code did not match. Attempts left · "+i));
  }
  assert.match(prompt,/Demo · first.*pending requests/);
  assert.deepEqual(calls[0],["repair_confirm",{device:"first",expectedId:"a".repeat(32),expectedRevision:data.revision,code:"abcdef01"}]);
  assert.match(root.textContent,/Repair ended after three incorrect codes/);
  assert.doesNotMatch(root.textContent,/Confirm repair/);
});

test("expired repair stops submission and success prompts for sync",async()=>{
  const data=repairData("confirm");
  const {root,input,click,calls}=await render(data);
  const win=root.ownerDocument.defaultView;
  const repair=data.devices.first.credentialRepair;
  win.confirm=()=>true;
  input("Repair code").value="12345678";
  const clock=win.Date.now;
  win.Date.now=()=>repair.expires*1000;
  await click("Confirm repair");
  assert.equal(calls.length,0);
  assert.match(root.textContent,/Repair expired/);
  win.Date.now=clock;
  await root.host.refresh();
  const original=root.host.h.callWS;
  root.host.h.callWS=async msg=>{
    if(msg.op!=="repair_confirm")return original(msg);
    repair.state="idle";
    return {ok:true};
  };
  input("Repair code").value="12345678";
  await click("Confirm repair");
  assert.match(root.textContent,/Phone credential replaced. Sync twice/);
  assert.doesNotMatch(root.textContent,/Confirm repair/);
});

test("hidden dashboard clears before suspension, refuses background reads and ignores late responses",async t=>{
  for(const pending of ["read","access"]){
    const {panel,visible,tick,timers,data,window}=await sessionPanel(t);
    let finish,reads=0,hidden=false;
    const doc=window.document;
    Object.defineProperty(doc,"hidden",{get:()=>hidden});
    panel.h.callWS=()=>new Promise(resolve=>{reads++;finish=resolve});
    const request=pending==="read"?panel.refresh():tick();
    hidden=true;
    doc.dispatchEvent(new window.Event("visibilitychange"));
    assert.ok(!visible());
    assert.equal(timers.size,0);
    assert.match(panel.shadowRoot.textContent,/Dashboard hidden/);
    finish(data);
    await request;
    await panel.refresh();
    assert.equal(reads,1);
    hidden=false;
    doc.dispatchEvent(new window.Event("visibilitychange"));
    assert.ok(!visible());
    assert.equal(reads,1);
    panel.h.callWS=async()=>({...data,children:{}});
    await panel.shadowRoot.querySelector("button").onclick();
    assert.ok(!visible());
    assert.equal(timers.size,1);
  }
});

test("phone cards flag app control problems without treating pauses or temporary access as failures",async()=>{
  const requestedApps={},apps={};
  const rows=[
    ["block","protected"],["block","failed"],["ask","unprepared"],["allow","missing"],
    ["allow","external"],["allow","suspended"],["install","allowed"],["allow","reserved"],
    ["block","hidden"],["allow","hidden"],["allow","paused"],["ask","allowed"],
    ["install","missing"],["hide","hidden"],["block","suspended"],["ask","paused"],
    ["allow","allowed"],["block","missing"],["hide",null]
  ];
  rows.forEach(([mode,value],i)=>{
    requestedApps["org.example.app"+i]=mode;
    if(value)apps["org.example.app"+i]=value;
  });
  const status={revision:5,owner:true,managed:true,parent:false,apps};
  const phone={confirmed:true,child:"Demo",requestedApps,status,freshness:"recent"};
  const data={revision:5,rights:["profiles","manage"],devices:{phone},profiles:{},children:{},permissions:{}};
  const {root}=await render(data);
  const warning=root.querySelector('[role="status"]');
  assert.match(warning.textContent,/App controls need attention · 10\./);
  assert.equal(warning.closest("details"),null);
  assert.match(root.textContent,/Apps without a report · 1\./);
  assert.match(root.textContent,/cannot suspend this app/);
  assert.match(root.textContent,/Another administrator/);
  assert.match(root.textContent,/Prepare the kiosk again in parent mode/);
  for(const override of [{freshness:"stale"},{freshness:"clock mismatch"},{status:{...status,revision:4}},
      {status:{...status,parent:true}},{status:{...status,parent:undefined}}]){
    const view=await render({...data,devices:{phone:{...phone,...override}}});
    assert.doesNotMatch(view.root.textContent,/App controls need attention|Apps without a report|Another administrator/);
  }
  for(const right of data.rights){
    const view=await render({...data,rights:[right]});
    assert.doesNotMatch(view.root.textContent,/App controls need attention|org.example.app|Apps without a report/);
  }
  phone.status={...status,owner:false,managed:false,apps:{"org.example.app0":"limited"}};
  assert.match((await render(data)).root.textContent,/Only the shortcut is restricted/);
});

test("a report change marks the snapshot without discarding unsaved edits",async t=>{
  const {panel,tick,data,visible}=await sessionPanel(t);
  data.reportStamp="snapshot";
  data.devices={phone:{child:"Sample",confirmed:true,freshness:"recent",staleMinutes:30}};
  let current="snapshot";
  panel.h.callWS=async({op,args})=>{
    if(op==="read")return {...data,reportStamp:current};
    assert.equal(args.reports,true);
    return {accessStamp:data.accessStamp,reportStamp:current};
  };
  await panel.refresh();
  const notices=()=>Array.from(panel.shadowRoot.querySelectorAll(".report-change"));
  const original=panel.shadowRoot.querySelector("section");
  await tick();
  assert.equal(notices().length,2);
  assert.ok(notices().every(n=>n.hidden));
  current="next";
  await tick();
  assert.ok(visible());
  assert.ok(notices().every(n=>!n.hidden));
  assert.equal(panel.shadowRoot.querySelector("section"),original);
  await panel.refresh();
  assert.ok(notices().every(n=>n.hidden));
});

test("Apple Music access and daily limits stay independent and reject duplicate package rules",async()=>{
  const {root,input,click,calls}=await renderRoadmap(scheduleData());
  root.ownerDocument.defaultView.confirm=()=>false;
  const music="com.apple.android.music",access=input("Apple Music access");
  assert.equal(access.value,"");
  assert.match(root.textContent,/cannot filter explicit songs or verify Apple Music content settings/);
  input("Android package name").value=music;
  await click("Add app");
  assert.match(root.textContent,/Use Apple Music access above/);
  await click("Add Apple Music limit");
  assert.equal(input("Daily minutes · "+music).value,"15");
  await click("Review changes");
  assert.deepEqual(calls[0][1].settings.apps,{});
  assert.deepEqual(calls[0][1].settings.appMinutes,{[music]:15});
  for(const value of ["allow","ask","block","hide","install"]){
    access.value=value;
    access.onchange();
    await click("Review changes");
    assert.deepEqual(calls.at(-1)[1].settings.apps,{[music]:value});
  }
  access.value="";
  await click("Remove limit");
  await click("Review changes");
  assert.deepEqual(calls.at(-1)[1].settings.apps,{});
  assert.deepEqual(calls.at(-1)[1].settings.appMinutes,{});
});

test("app overrides show inherited rules, preserve explicit matches and follow a changed profile",async()=>{
  const data=scheduleData(),music="com.apple.android.music",reader="org.example.reader";
  data.profiles.Family.apps={[music]:"allow",[reader]:"allow","org.example.first":"hide"};
  data.profiles.Other={...data.profiles.Family,apps:{[music]:"block",[reader]:"block","org.example.second":"ask"}};
  data.children.Demo={profile:"Family",overrides:{apps:{[reader]:"allow"}}};
  const {input,click,calls,root}=await render(data);
  assert.equal(input(reader).value,"allow");
  assert.equal(input("org.example.first").value,"");
  const choice=input("Apple Music access");
  assert.equal(choice.value,"");
  assert.match(root.textContent,/From profile · Allow · com.apple.android.music/);
  const profile=input("Profile");
  profile.value="Other";
  profile.onchange();
  const child=choice.closest("section");
  assert.doesNotMatch(child.textContent,/org.example.first/);
  assert.match(child.textContent,/org.example.second/);
  assert.match(child.textContent,/From profile · Block requested/);
  assert.equal(input(reader).value,"allow");
  choice.value="block";
  await click("Save child");
  assert.deepEqual(calls[0][1].overrides.apps,{[reader]:"allow",[music]:"block"});
  const second=await render(data);
  second.input(reader).value="";
  await second.click("Save child");
  assert.deepEqual(second.calls[0][1].overrides,{});
});

test("app editor rejects invalid packages and counts inherited packages toward the limit",async()=>{
  const data=scheduleData();
  data.profiles.Family.apps=Object.fromEntries(Array.from({length:200},(_,i)=>["org.example.item"+i,"hide"]));
  data.children.Demo={profile:"Family",overrides:{}};
  const {root,input,click,calls}=await render(data);
  input("Android package name").value="org.kidsphone.agent";
  await click("Add app");
  assert.match(root.textContent,/Enter a valid Android app package/);
  input("Apple Music access").value="allow";
  await click("Save child");
  assert.equal(calls.length,0);
  assert.match(root.textContent,/at most 200 app rules/);
});

test("shared profile review identifies retained app rules and limits before a parent commits",async()=>{
  const music="com.apple.android.music",data=scheduleData();
  data.profiles.Family.apps={[music]:"allow"};
  data.profiles.Family.appMinutes={[music]:15};
  data.children.Demo={profile:"Family",overrides:{apps:{[music]:"allow"},appMinutes:{[music]:0}}};
  const {root,calls,click}=await renderRoadmap(data);
  const profile=Array.from(root.querySelectorAll("section")).find(s=>s.textContent.includes("Review changes"));
  const field=label=>Array.from(profile.querySelectorAll("label")).find(e=>e.textContent.startsWith(label)).querySelector("select,input");
  field("Apple Music access").value="block";
  field("Daily minutes · "+music).value="5";
  let message="";
  root.ownerDocument.defaultView.confirm=text=>{message=text;return false};
  await click("Review changes");
  assert.match(message,/Demo · Apple Music · Allow/);
  assert.match(message,/Demo · Apple Music · shared time only/);
  assert.equal(calls.length,1);
  assert.equal(calls[0][1].expectedRevision,8);
  assert.equal(calls[0][0],"preview");
});

test("texting defaults and child override preview follow the selected profile and preserve other requests",async()=>{
  const data=contactData();
  data.profiles.Quiet={...data.profiles.Family,texting:"receive"};
  const {input,root,click,calls}=await render(data);
  assert.equal(input("Profile texting").value,"approved");
  const profile=input("Profile"),child=input("Child texting"),requests=input("Contact requests");
  assert.equal(child.value,"");
  assert.match(root.textContent,/From profile · Send and receive/);
  profile.value="Quiet";
  profile.onchange();
  assert.match(root.textContent,/From profile · Receive only/);
  assert.equal(requests.disabled,true);
  child.value="approved";
  child.onchange();
  assert.equal(requests.disabled,false);
  requests.value="yes";
  child.value="off";
  child.onchange();
  assert.match(root.textContent,/Child override · Off/);
  assert.match(root.textContent,/earlier messages stay hidden/);
  assert.equal(requests.disabled,true);
  await click("Save child");
  assert.equal(calls[0][1].profile,"Quiet");
  assert.deepEqual(calls[0][1].overrides,{texting:"off",requests:{schedule:{enabled:true},contact:{enabled:true}}});
  data.children.Demo.overrides.texting="off";
  const reset=await render(data);
  reset.input("Child texting").value="";
  await reset.click("Save child");
  assert.deepEqual(reset.calls[0][1].overrides,{requests:{schedule:{enabled:true}}});
});

test("profile texting review calls out preserved overrides and hidden history",async()=>{
  const data=contactData();
  data.children.Demo.overrides.texting="receive";
  const {input,root,click,calls}=await render(data);
  let message;
  root.ownerDocument.defaultView.confirm=text=>{message=text;return true;};
  input("Profile texting").value="off";
  await click("Review changes");
  assert.match(message,/Texting · Off/);
  assert.match(message,/Earlier texts stay hidden/);
  assert.match(message,/Kept texting overrides · Demo/);
  assert.deepEqual(calls.map(([op,args])=>[op,args.settings.texting]),[["preview","off"],["profile","off"]]);
});

test("texting controls require contacts and profiles while other edits preserve the saved mode",async()=>{
  const data=contactData();
  data.children.Demo.overrides.texting="off";
  data.devices.phone12345678.textingMode="off";
  data.rights=data.rights.filter(r=>r!=="contacts");
  const {input,root,click,calls}=await render(data);
  assert.equal(input("Child texting").disabled,true);
  assert.equal(input("Profile texting").disabled,true);
  assert.doesNotMatch(root.textContent,/Reset all overrides|Requested texting/);
  input("Child texting").value="approved";
  await click("Save child");
  assert.equal(calls[0][1].overrides.texting,"off");
  const contact=await render({...data,rights:["manage","contacts"]});
  assert.doesNotMatch(contact.root.textContent,/Child texting|Profile texting/);
  assert.match(contact.root.textContent,/Requested texting · Off/);
});

test("texting reports separate requested mode, capability, freshness and SMS role",async()=>{
  const data=contactData();
  const phone=data.devices.phone12345678;
  for(const mode of ["off","receive"]){
    phone.textingMode=mode;
    const {root}=await render(data);
    assert.doesNotMatch(root.textContent,/Approve temporary texting/);
    assert.ok(!root.textContent.includes(data.requests.one.number));
    assert.match(root.textContent,/Texting mode support unconfirmed/);
  }
  assert.match((await render(data)).root.textContent,/Receive only falls back to no approved numbers/);
  phone.status={revision:data.revision,textingModes:true,sms:false};
  phone.freshness="stale";
  assert.doesNotMatch((await render(data)).root.textContent,/Phone reports texting mode support/);
  phone.freshness="recent";
  phone.status.revision--;
  assert.match((await render(data)).root.textContent,/Waiting for a recent report for this policy/);
  phone.status.revision++;
  const {root}=await render(data);
  assert.match(root.textContent,/Requested texting · Receive only/);
  assert.match(root.textContent,/Phone reports texting mode support/);
  assert.match(root.textContent,/Default SMS role unconfirmed/);
});

test("default app and SMS handoff warnings distinguish loss, unknown, stale and recovery",async()=>{
  const data=contactData(),phone=data.devices.phone12345678;
  phone.freshness="recent";
  phone.textingMode="approved";
  const status=phone.status={revision:data.revision,textingModes:true};
  const message=async()=>(await render(data)).root.textContent;
  const legacy=await message();
  assert.match(legacy,/Default launcher unconfirmed/);
  assert.match(legacy,/Default SMS role unconfirmed/);
  assert.match(legacy,/Unknown SMS permissions · read, receive, send/);
  Object.assign(status,{home:false,sms:false,smsRead:false,smsReceive:1,smsSend:false});
  const lost=await message();
  assert.match(lost,/Kids Phone is not the default launcher/);
  assert.match(lost,/Select Kids Phone as the default SMS app/);
  assert.match(lost,/Missing SMS permissions · read, send/);
  assert.match(lost,/Unknown SMS permissions · receive/);
  for(const freshness of ["stale","pending","recent"]){
    phone.freshness=freshness;
    status.revision=freshness==="recent"?data.revision-1:data.revision;
    const waiting=await message();
    assert.match(waiting,/Sync the current policy before checking default apps/);
    assert.doesNotMatch(waiting,/Missing SMS permissions|Unknown SMS permissions|Select Kids Phone as the default SMS app|is not the default launcher/);
  }
  Object.assign(status,{revision:data.revision,home:true,sms:true,smsRead:true,smsReceive:true,smsSend:true});
  const recovered=await message();
  assert.match(recovered,/Phone reports SMS permissions for read, receive, send/);
  assert.doesNotMatch(recovered,/Unknown SMS permissions|Missing SMS permissions|Default SMS role unconfirmed|Default launcher unconfirmed/);
  data.rights=data.rights.filter(right=>right!=="contacts");
  assert.doesNotMatch(await message(),/Phone reports SMS permissions/);
});

test("silent retention needs incoming SMS access even with texting disabled",async()=>{
  const data=contactData(),phone=data.devices.phone12345678;
  phone.freshness="recent";
  const status=phone.status={revision:data.revision,home:true,sms:true,textingModes:true,smsRead:true,smsSend:false};
  for(const mode of ["off","receive"]){
    phone.textingMode=mode;
    status.smsReceive=false;
    const lost=(await render(data)).root.textContent;
    assert.match(lost,/Missing SMS permissions · receive\./);
    assert.match(lost,/even when texting is off/);
    status.smsReceive=true;
    const recovered=(await render(data)).root.textContent;
    assert.match(recovered,/Phone reports SMS permissions for read, receive\./);
    assert.doesNotMatch(recovered,/Missing SMS permissions|Unknown SMS permissions/);
  }
});

test("kiosk app observations distinguish configured lists from current lock evidence",async()=>{
  const status={revision:8,owner:true,managed:true,parent:false,home:true,usage:true,kiosk:true,lockInterrupted:false,
    activityGuard:true,systemGuard:true,apps:{"org.example.reader":"allowed","org.example.game":"hidden"}};
  const phone={child:"Sample",confirmed:true,freshness:"recent",
    requestedApps:{"org.example.reader":"allow","org.example.game":"hide"}};
  async function view(values={},freshness="recent"){
    const data={revision:8,rights:["profiles","manage"],profiles:{},children:{},permissions:{},
      devices:{phone:{...phone,freshness,status:{...status,...values}}}};
    const {root}=await render(data);
    return [...root.querySelectorAll("details")].find(d=>d.querySelector("summary")?.textContent.includes("Configured apps")).textContent;
  }
  const current=await view();
  assert.match(current,/On kiosk allowlist/);
  assert.match(current,/Off kiosk allowlist/);
  assert.match(current,/Phone reported a locked kiosk with matching safeguards/);
  assert.doesNotMatch(await view({usage:false}),/Agent usage access is off/);
  assert.doesNotMatch(await view({usage:undefined}),/Agent usage access is unknown/);
  assert.doesNotMatch(await view({usage:false},"stale"),/Agent usage access is off/);
  for(const changed of [{home:false},{home:undefined},{kiosk:false},{kiosk:undefined},{lockInterrupted:true},{lockInterrupted:undefined},
      {systemGuard:false},{activityGuard:false},{managed:false},{owner:false},{parent:true},{parent:undefined}]){
    const text=await view(changed);
    assert.doesNotMatch(text,/Phone reported a locked kiosk with matching safeguards/);
    assert.match(text,/Kiosk enforcement unverified/);
  }
  for(const freshness of ["stale","clock mismatch"]){
    const text=await view({},freshness);
    assert.match(text,/Kiosk enforcement unverified/);
    assert.doesNotMatch(text,/Phone reported a locked kiosk with matching safeguards/);
  }
  assert.doesNotMatch(await view({revision:7}),/On kiosk allowlist|Off kiosk allowlist|Phone reported a locked kiosk/);
});

test("profile review includes household effects without private rule details",async()=>{
  const data=switchData("pending");
  const rule=data.children.Demo.switchRule;
  rule.impact={pauses:2,activePauses:1,installs:1,switches:0,rewards:0,requests:3};
  const {root,click}=await render(data);
  assert.match(root.textContent,/Pause rules · 2 \/ Running pauses · 1/);
  let prompt;
  root.ownerDocument.defaultView.confirm=text=>{prompt=text;return false};
  await click("Approve switch");
  assert.match(prompt,/Installation approvals · 1 \/ Request records · 3/);
  assert.doesNotMatch(prompt,/Reward rules|Other profile switches/);
  rule.impact=null;
  const limited=await render(data);
  assert.match(limited.root.textContent,/Some household rules are restricted/);
  assert.doesNotMatch(limited.root.textContent,/Pause rules · 2|Approve switch/);
  assert.match(limited.root.textContent,/Cancel switch/);
});

test("uncertain storage clears controls and requires a fresh read before retry",async()=>{
  const {root,click}=await render({setup:true});
  const calls=[];
  root.host.h.callWS=async ({op})=>{
    calls.push(op);
    if(op==="read")return {setup:true};
    throw {code:"storage_error"};
  };
  await click("Designate me");
  assert.match(root.querySelector("#error").textContent,/Changes may have been saved/);
  assert.deepEqual([...root.querySelectorAll("button")].map(b=>b.textContent),["Refresh status"]);
  await click("Refresh status");
  assert.deepEqual(calls,["claim","read"]);
  assert.equal(root.querySelector("#error").textContent,"");
});

const enrollmentData={
  rights:["manage","devices","contacts","location"],permissions:{},revision:1,family:[],devices:{},
  profiles:{Primary:{}},children:{Demo:{profile:"Primary",numbers:[],overrides:{}}}
};

test("HTTP dashboard selects only the configured HTTPS route for pairing",async t=>{
  const {root,input,click,calls}=await render(enrollmentData,null,{
    internal_url:"http://home.example.org:8123",external_url:"https://remote.example.org/"
  },"http://home.example.org:8123/kids-phone");
  t.after(()=>root.ownerDocument.defaultView.close());
  assert.equal(input("Local HTTPS address").value,"https://remote.example.org");
  assert.match(root.textContent,/one shared address/);
  assert.equal(input("External HTTPS address").value,"https://remote.example.org");
  await click("Pair phone");
  assert.deepEqual(calls,[["pair",{child:"Demo",hosts:["https://remote.example.org"]}]]);
  assert.ok(root.querySelector("img"));
  input("External HTTPS address").dispatchEvent(new root.ownerDocument.defaultView.Event("input"));
  assert.equal(root.querySelector("img"),null);
});

test("pairing requires one usable HTTPS origin and refuses a malformed second address",async t=>{
  const {root,input,click,calls}=await render(enrollmentData,null,{},"http://home.example.org/");
  t.after(()=>root.ownerDocument.defaultView.close());
  await click("Pair phone");
  assert.match(root.textContent,/Enter at least one HTTPS address/);
  input("External HTTPS address").value="https://remote.example.org";
  for(const bad of ["http://home.example.org","https://example.org/kids-phone","https://name@example.org",
                    "https://example.org:0","https://example.org?","https://example.org#","https://example.org\\x"]){
    input("Local HTTPS address").value=bad;
    await click("Pair phone");
    assert.match(root.textContent,/Check the local HTTPS address/);
    assert.equal(calls.length,0);
  }
  input("Local HTTPS address").value="https://REMOTE.example.org:443/";
  await click("Pair phone");
  assert.deepEqual(calls[0][1].hosts,["https://remote.example.org"]);
});

test("pairing preserves two distinct HTTPS routes and respects local priority",async t=>{
  const {root,click,calls}=await render(enrollmentData,null,{
    internal_url:"https://home.example.org:8123/",external_url:"https://remote.example.org"
  },"https://remote.example.org/kids-phone");
  t.after(()=>root.ownerDocument.defaultView.close());
  await click("Pair phone");
  assert.deepEqual(calls[0][1].hosts,["https://home.example.org:8123","https://remote.example.org"]);
});

test("guided setup rejects duplicate siblings without writing a partial family",async()=>{
  const {root,calls,input,click}=await render({...enrollmentData,children:{}});
  assert.ok(root.querySelector("main.simple"));
  input("Display name").value="Alex, Taylor, alex";
  await click("Add child");
  assert.equal(calls.length,0);
  assert.match(root.textContent,/already in use/);
});

test("guided view keeps edits and gives each child a distinct pairing action",async t=>{
  const children=Object.fromEntries(["Alex","Taylor","Sam","Robin"].map(name=>[name,enrollmentData.children.Demo]));
  const {root,calls,click}=await render({...enrollmentData,children},null,{external_url:"https://home.example.org"});
  t.after(()=>root.ownerDocument.defaultView.close());
  const cards=root.querySelectorAll("article.member");
  assert.equal(cards.length,4);
  await Array.from(cards[2].querySelectorAll("button")).find(b=>b.textContent==="Connect phone").onclick();
  await click("Pair phone");
  assert.deepEqual(calls,[["pair",{child:"Sam",hosts:["https://home.example.org"]}]]);
  await click("Back to family");
  assert.equal(root.querySelector("img"),null);
  assert.equal(root.querySelectorAll("article.member").length,4);
  await click("Advanced settings");
  assert.equal(root.querySelector("main").classList.contains("simple"),false);
  await click("Family overview");
  assert.equal(root.querySelectorAll("article.member").length,4);
});


test("one HTTPS origin fills both address fields even on the external dashboard",async()=>{
  for(const config of [{},{internal_url:"http://home.example.org:8123",external_url:"https://remote.example.org"}]){
    const {input}=await render(enrollmentData,null,config,"https://remote.example.org/kids-phone");
    for(const field of ["Local HTTPS address","External HTTPS address"])
      assert.equal(input(field).value,"https://remote.example.org");
  }
});

test("a pending contact defaults to the requesting child and explicit groups",async()=>{
  const {calls,click,input,root}=await render({
    revision:9,rights:["contacts"],devices:{},family:[],children:{Demo:{profile:"Primary",numbers:[]}},
    directory:{groups:["Friends"],entries:[]},
    suggestions:{abc:{child:"Demo",name:"Sample",number:"+1"+"2025550188",address:"Example Street"}}
  });
  assert.equal(root.querySelector("#error").textContent,"");
  await click("Review contact");
  assert.equal(input("Postal address").value,"Example Street");
  input("Friends").checked=true;
  await click("Approve contact");
  assert.deepEqual(calls[0],["directory",{action:"save",child:"Demo",request:"abc",family:false,
    name:"Sample",number:"+1"+"2025550188",address:"Example Street",groups:["Friends"],expectedRevision:9}]);
});

test("texting rule editor saves explicit directions, scope and fallback in order",async()=>{
  const {calls,click,input,root}=await render({
    revision:11,rights:["contacts","profiles","location"],devices:{},family:[],profiles:{},availableZones:["zone.campus"],
    children:{Demo:{profile:"Primary",numbers:[],textZones:["zone.campus"],textPlan:null}},
    directory:{groups:["Parents","Friends"],entries:[]},suggestions:{}
  });
  await root.querySelector(".switcher button:nth-child(2)").onclick();
  await click("Texting policies");
  await click("New texting policy");
  input("Policy name").value="School";
  input("Location").value="zone.campus";
  await click("Use in preview");
  await click("Save texting policies");
  const [op,args]=calls[0];
  assert.equal(op,"text_plan");
  assert.equal(args.child,"Demo");
  assert.equal(args.expectedRevision,11);
  assert.equal(args.rules[0].zone,"zone.campus");
  assert.deepEqual(args.rules[0].send.groups,["Parents"]);
  assert.deepEqual(args.rules[0].receive.groups,["Parents","Friends"]);
  assert.equal(args.rules[1].send,"all");
});

test("family contacts open inside the guided view and return to the overview",async t=>{
  const {root,click}=await render({...enrollmentData,children:{One:enrollmentData.children.Demo,Two:enrollmentData.children.Demo},
    directory:{groups:["Friends"],entries:[]},suggestions:{}});
  t.after(()=>root.ownerDocument.defaultView.close());
  await click("Contacts");
  const book=root.querySelector(".guided .directory");
  assert.ok(book);
  assert.equal(book.ownerDocument.defaultView.getComputedStyle(book).display,"block");
  await click("← Family overview");
  assert.equal(root.querySelectorAll("article.member").length,2);
});

test("primary navigation retains the child and preview when changing priorities",async t=>{
  const base={name:"Everyday",days:"daily",start:"",end:"",zone:"",send:"all",receive:"all"};
  const child={profile:"Primary",numbers:[],overrides:{},textZones:[],textPlan:{rules:[
    {...base,name:"Dinner",start:"17:00",end:"19:00"},
    {...base,name:"Homework",start:"16:00",end:"18:00"},base]}};
  const {root,click,calls,input}=await render({...enrollmentData,children:{One:child,Two:child},
    directory:{groups:["Friends"],entries:[]},suggestions:{}});
  t.after(()=>root.ownerDocument.defaultView.close());
  assert.deepEqual([...root.querySelectorAll(".primaryNav button")].map(b=>b.textContent),["Family","Contacts","Policies"]);
  await click("Contacts");
  await root.querySelectorAll(".switcher button")[2].onclick();
  await click("Policies");
  assert.match(root.querySelector(".directory h3").textContent,/for Two/);
  const time=input("Preview time");
  time.value="17:30";
  time.dispatchEvent(new root.ownerDocument.defaultView.Event("change",{bubbles:true}));
  assert.match(root.querySelector(".winning").textContent,/Dinner/);
  await click("Move down");
  assert.match(root.querySelector(".winning").textContent,/Homework/);
  assert.equal(root.querySelectorAll(".directoryTitle button").length,1);
  assert.equal(calls.length,0);
  await click("Save texting policies");
  assert.equal(calls[0][1].child,"Two");
  assert.equal(calls[0][1].rules[0].name,"Homework");
});

test("contacts-only access hides policy controls and keeps the personal address book scoped",async t=>{
  const {root,click}=await render({revision:3,rights:["contacts"],family:[],devices:{},
    children:{One:{profile:"Primary",numbers:[]},Two:{profile:"Primary",numbers:[]}},
    directory:{groups:["Friends"],entries:[{id:"sample",child:"Two",name:"Person Two",
      number:"+1"+"2025550191",address:"Demo Road",memberships:{Two:["Friends"]}}]}});
  t.after(()=>root.ownerDocument.defaultView.close());
  assert.doesNotMatch(root.querySelector(".directory").textContent,/Texting policies|Demo Road/);
  await root.querySelectorAll(".switcher button")[2].onclick();
  assert.match(root.querySelector(".directory .person").textContent,/Demo Road/);
  await click("Groups");
  assert.match(root.querySelector(".groupRow").textContent,/Person Two/);
});

test("Family list is shared and each child adds only their own contacts",async t=>{
  const entries=[null,"One","Two"].map((child,i)=>({child,id:String(i),name:child||"Shared",
    number:"+1"+"202555019"+i,address:"",memberships:{One:["Friends"]}}));
  const record=i=>({...enrollmentData.children.Demo,numbers:[entries[i].number]});
  const {root,click,input,calls}=await render({...enrollmentData,family:[entries[0].number],
    children:{One:record(1),Two:record(2)},directory:{groups:["Friends"],entries}});
  t.after(()=>root.ownerDocument.defaultView.close());
  await click("Contacts");
  const names=()=>[...root.querySelectorAll(".person strong")].map(n=>n.textContent);
  assert.deepEqual(names(),["Shared"]);
  await click("Add contact");
  assert.equal(input("Share name").value,"family");
  await click("Cancel");
  await root.querySelectorAll(".switcher button")[1].onclick();
  assert.deepEqual(names(),["One","Shared"]);
  await click("Add contact");
  assert.equal(input("Share name").value,"child");
  await click("Cancel");
  await root.querySelectorAll(".switcher button")[2].onclick();
  assert.deepEqual(names(),["Two","Shared"]);
  await click("Family list");
  await click("Edit contact");
  await click("Save contact");
  assert.equal(calls[0][1].family,true);
  assert.deepEqual(calls[0][1].groups,[]);
});

test("address lookup is explicit, fills only on selection and supports offline edits",async t=>{
  const {root,click,input,calls}=await render({...enrollmentData,directory:{entries:[],groups:[]}});
  const win=root.ownerDocument.defaultView;
  t.after(()=>win.close());
  let sent;
  win.fetch=async(url,opts)=>{
    sent=[url,opts];
    return {ok:true,json:async()=>({features:[{properties:{housenumber:"12",street:"Demo  Road",
      city:"Example",state:"CA",postcode:"12345",country:"USA"}}]})};
  };
  await click("Contacts");
  await click("Add contact");
  const address=input("Postal address");
  input("Contact name").value="Private";
  address.value="12 demo example";
  address.dispatchEvent(new win.Event("input",{bubbles:true}));
  assert.equal(sent,undefined);
  await click("Find address");
  assert.equal(sent[0].searchParams.get("q"),address.value);
  assert.equal(sent[1].credentials,"omit");
  assert.equal(sent[1].referrerPolicy,"no-referrer");
  assert.equal(address.value,"12 demo example");
  await click("12 Demo Road");
  assert.equal(address.value,"12 Demo Road, Example, CA 12345, USA");
  win.fetch=async()=>{throw Error()};
  await click("Find address");
  assert.match(root.textContent,/lookup unavailable/);
  assert.equal(calls.length,0);
  input("Phone number").value="+1"+"2025550190";
  await click("Save contact");
  assert.equal(calls[0][1].address,address.value);
  assert.equal(calls[0][1].family,true);
});

test("home country persists independently of travel and international numbers override it",async t=>{
  for(const [country,raw,expected] of [
    [undefined,"(202) 555-0191","1"+"2025550191"],
    ["GB","020 7946 0123","44"+"2079460123"],
    ["GB","+1 (202) 555-0191","1"+"2025550191"],
    ["US","00 44 20 7946 0123","44"+"2079460123"]
  ]){
    const {root,click,input,calls}=await render({...enrollmentData,
      directory:{entries:[],groups:[],country}},null,{country:"US"});
    t.after(()=>root.ownerDocument.defaultView.close());
    await click("Contacts");
    assert.equal(input("Family home country").value,country||"US");
    await click("Add contact");
    input("Contact name").value="Example";
    const field=input("Phone number");
    field.value=raw;
    field.onblur();
    assert.match(field.value,/^\+\d+ /);
    await click("Save contact");
    assert.equal(calls[0][1].number,"+"+expected);
    assert.equal(calls[0][1].country,country?undefined:"US");
  }
});

test("phone reports follow the Family and child tabs and reject outdated snapshots",async t=>{
  const {panel,data}=await sessionPanel(t);
  const first={child:"Demo",suffix:"111111",receipt:"current"};
  const second={child:"Second",suffix:"222222",receipt:"pending"};
  Object.assign(data,enrollmentData,{directory:{entries:[],groups:[]},suggestions:{},contactStamp:"a",
    children:{...enrollmentData.children,Second:enrollmentData.children.Demo},
    contactReports:[first,second],reportStamp:"phone"});
  const root=panel.shadowRoot;
  const report=()=>root.querySelector(".contactReports").textContent;
  await panel.refresh();
  await root.querySelector('.primaryNav [data-page="contacts"]').onclick();
  assert.match(report(),/Second · 222222 · Still reporting earlier settings/);
  assert.doesNotMatch(report(),/111111/);
  await root.querySelectorAll(".switcher button")[1].onclick();
  assert.match(report(),/Phone reported the latest settings/);
  const update=async(receipt,revision=1)=>{
    panel.h.callWS=async({args})=>{
      assert.deepEqual({...args},{reports:true,contactStamp:"a"});
      return {accessStamp:"first",revision,reportStamp:"next",contactReports:[{...first,receipt},second]};
    };
    await panel.checkAccess();
    assert.doesNotMatch(report(),/Second/);
  };
  await update("stale");
  assert.match(report(),/No recent settings report/);
  await update("hold");
  assert.match(report(),/Recovery required/);
  await update("current",2);
  assert.match(report(),/Settings changed elsewhere/);
  assert.doesNotMatch(report(),/reported the latest/);
});

test("requests arrive in the open list and preserve contact drafts",async t=>{
  const {panel,data}=await sessionPanel(t);
  Object.assign(data,enrollmentData,{directory:{entries:[],groups:[]},suggestions:{},contactStamp:"a"});
  const root=panel.shadowRoot;
  const click=text=>[...root.querySelectorAll("button")].find(b=>b.textContent.startsWith(text)).onclick();
  await panel.refresh();
  await click("Contacts");
  await root.querySelectorAll(".switcher button")[1].onclick();
  await click("Requests (0)");
  const item={name:"Sample",child:"Demo",number:"+1"+"2025550199",address:""};
  panel.h.callWS=async({args})=>{
    assert.equal(args.contactStamp,"a");
    return {accessStamp:"first",contactStamp:"b",revision:1,suggestions:{abc:item}};
  };
  await panel.checkAccess();
  assert.match(root.querySelector(".sheet").textContent,/Review contact/);
  assert.match(root.querySelector(".primaryNav").textContent,/1 pending/);
  await click("Review contact");
  const name=root.querySelector(".stage input");
  name.value="Draft";
  panel.h.callWS=async()=>({accessStamp:"first",contactStamp:"c",revision:1,
    suggestions:{abc:item,def:{...item,name:"Second"}}});
  await panel.checkAccess();
  assert.equal(root.querySelector(".stage input").value,"Draft");
  assert.match(root.querySelector(".primaryNav").textContent,/2 pending/);
  await click("Cancel");
  assert.match(root.querySelector(".sheet").textContent,/Second/);
});

test("typed suggestions retain house and unit, filter unrelated streets and can be disabled",async t=>{
  const {root,click,input}=await render({...enrollmentData,directory:{entries:[],groups:[]}});
  const win=root.ownerDocument.defaultView;
  t.after(()=>win.close());
  let calls=0;
  win.fetch=async()=>{
    calls++;
    return {ok:true,json:async()=>({features:[
      {properties:{type:"street",name:"Sample Drive Southwest",city:"Demo"}},
      {properties:{street:"Other Road",housenumber:"42"}},
      {properties:{street:"Sample Drive",housenumber:"43"}}]})};
  };
  await click("Contacts");
  await click("Add contact");
  const address=input("Postal address");
  address.value="42 Sample Dr SW Apt 7";
  address.dispatchEvent(new win.Event("input",{bubbles:true}));
  assert.equal(calls,0);
  await new Promise(resolve=>setTimeout(resolve,950));
  assert.equal(calls,1);
  assert.equal(root.querySelectorAll(".addressMatches button").length,1);
  await click("42 Sample Drive Southwest Apt 7");
  assert.equal(address.value,"42 Sample Drive Southwest Apt 7, Demo");
  input("Suggest addresses").click();
  address.dispatchEvent(new win.Event("input",{bubbles:true}));
  await new Promise(resolve=>setTimeout(resolve,950));
  assert.equal(calls,1);
});

test("Accounts is parent only and requests explicit policy review",async t=>{
  const data=approvalData();
  data.devices.phone.accountChecks={google:true,emmInstalled:true,relay:true,sms:true,at:Date.now()/1000};
  const {root,input,click,calls}=await render(data);
  t.after(()=>root.ownerDocument.defaultView.close());
  assert.match(root.textContent,/ManageEngine/);
  assert.match(root.textContent,/SMS read · Granted/);
  const send=[...root.querySelectorAll("button")].find(b=>b.textContent==="Send to phone");
  assert.ok(send.disabled);
  const kind=input("Account type");
  assert.deepEqual([...kind.options].map(o=>o.value),["personal","workspace","school","supervised"]);
  kind.value="workspace";kind.onchange();
  assert.match(root.textContent,/Android EMM/);
  const email=input("Intended email");
  email.value="student@example.org";email.oninput();
  const check=input("I checked the account");check.checked=true;check.onchange();
  assert.equal(send.disabled,false);
  await click("Send to phone");
  assert.deepEqual(calls[0],["account_setup",{device:"phone",expectedId:"",action:"add",
    email:email.value,kind:"workspace",reviewed:true}]);
  data.rights=["devices"];
  assert.doesNotMatch((await render(data)).root.textContent,/Android Relay readiness/);
  data.rights=["manage","devices"];
  data.devices.phone.confirmed=false;
  assert.doesNotMatch((await render(data)).root.textContent,/Android Relay readiness/);
});

test("family protection reports expire in place and never mix settings revisions",async t=>{
  const {panel,data}=await sessionPanel(t);
  const status={revision:1,owner:true,managed:true,home:true,kiosk:true,parent:false,
    lockInterrupted:false,activityGuard:true,systemGuard:true,sms:true,textingModes:true,
    smsRead:true,smsReceive:true,smsSend:true,smsLine:true};
  const phone={child:"Demo",confirmed:true,freshness:"recent",textingMode:"approved",status};
  Object.assign(data,enrollmentData,{devices:{demo:phone},reportStamp:"first-report",livePhoneReports:true});
  await panel.refresh();
  const root=panel.shadowRoot;
  const card=root.querySelector("article.member");
  const check=card.querySelector("details");
  check.open=true;
  const current=/Phone reported a locked kiosk|SMS role and permissions reported/;
  assert.match(card.textContent,current);
  let last=data.reportStamp;
  async function change(next,revision=1){
    panel.h.callWS=async({op,args})=>{
      assert.equal(op,"access");
      assert.equal(args.phoneStamp,last);
      last+="x";
      return {accessStamp:"first",reportStamp:last,revision,phoneReports:next?{demo:{...phone,...next}}:{}};
    };
    await panel.checkAccess();
    assert.equal(root.querySelector("article.member"),card);
    assert.ok(check.open && check.isConnected);
    assert.doesNotMatch(card.textContent,current);
  }
  await change({freshness:"stale"});
  assert.match(card.textContent,/Report out of date/);
  await change({rollbackDetected:true});
  assert.match(card.textContent,/Sync blocked/);
  await change({},2);
  assert.match(card.textContent,/Settings changed/);
  await change(null);
  assert.match(card.textContent,/pairing changed/);
});

test("family card distinguishes pairing, kiosk safeguards and SMS setup",async t=>{
  const status={revision:1,owner:true,managed:true,home:true,kiosk:true,parent:false,
    lockInterrupted:false,activityGuard:true,systemGuard:true,sms:true,textingModes:true,
    smsRead:true,smsReceive:true,smsSend:true,smsLine:true};
  for(const [patch,label] of [
    [{},/Phone reported a locked kiosk/],[{owner:false},/kids can leave/],
    [{parent:true},/Parent mode/],[{lockInterrupted:true},/lock interrupted/],
    [{home:false},/unconfirmed/],[{activityGuard:false},/unconfirmed/],
    [{systemGuard:undefined},/unconfirmed/],[{revision:0},/Waiting for updated/],
    [{smsLine:false},/Check SMS setup/],[{smsLine:undefined},/Check SMS setup/],
    [{smsSend:false},/Check SMS setup/]
  ]){
    const device={child:"Demo",confirmed:true,freshness:"recent",textingMode:"approved",status:{...status,...patch}};
    const {root}=await render({...enrollmentData,devices:{demo:device}});
    t.after(()=>root.ownerDocument.defaultView.close());
    const card=root.querySelector("article.member").textContent;
    assert.match(card,label);
    assert.match(card,/Check before handoff/);
    if(patch.revision===0)assert.doesNotMatch(card,/reported a locked kiosk|permissions reported/);
  }
});

test("show Android app observations only on current phone reports",async()=>{
  const pkg="io.homeassistant.companion.android";
  const policies=Object.fromEntries(["required","background","optional","settings","messages","contacts","calendars"].map(k=>[k,{}]));
  const data={revision:7,rights:["location"],children:{Demo:{profile:"Primary"}},catalog:{[pkg]:"Home Assistant"},
    devices:{phone:{confirmed:true,child:"Demo",freshness:"recent",status:{}}},
    studio:{assignments:{Demo:{everyday:{}}},periods:{},policies},groups:[],
    studioReports:{phone:{period:"Everyday",revision:7,apps:{[pkg]:"installed"},checks:{[pkg]:"controlMissing"}}}};
  const {root}=await render(data);
  assert.match(root.textContent,/Home Assistant · Installed · Force stop still allowed/);
  assert.ok(root.querySelector(".studio details").open);
  data.studioReports.phone.revision=6;
  assert.doesNotMatch((await render(data)).root.textContent,/Force stop still allowed/);
});

test("parent request refresh keeps an edited duration and clears withdrawn approvals",async t=>{
  const {panel,data,tick}=await sessionPanel(t);
  Object.assign(data,{reportStamp:"a",livePhoneReports:true,parentRequests:{},revision:1,
    devices:{phone:{child:"Sample",confirmed:true}}});
  await panel.refresh();
  let rows={one:{child:"Sample",device:"phone",minutes:10,state:"pending",until:Math.floor(Date.now()/1000)+100}};
  panel.h.callWS=async()=>({accessStamp:"first",reportStamp:"a",parentRequests:rows});
  await tick();
  const root=panel.shadowRoot;
  const minutes=root.querySelector("article input[type=number]");
  assert.ok(minutes);
  minutes.value="3";
  rows={...rows,two:{...rows.one,device:"second"}};
  await tick();
  assert.ok(minutes.isConnected);
  assert.equal(minutes.value,"3");
  rows={one:{...rows.one,state:"approved",minutes:3}};
  await tick();
  assert.ok(!minutes.isConnected);
  assert.match(root.textContent,/Withdraw approval/);
  rows={};
  await tick();
  assert.doesNotMatch(root.textContent,/Withdraw approval|requests parent access/);
});

test("phone-reported texting mode changes the SMS permission review",async()=>{
  const data=contactData(),phone=data.devices.phone12345678;
  phone.textingMode="approved";
  phone.freshness="recent";
  phone.status={revision:data.revision,textingModes:true,parent:false,sms:true,
    smsRead:true,smsReceive:true,smsSend:false,agentTexting:"receive"};
  const text=async()=>(await render(data)).root.textContent;
  const receive=await text();
  assert.match(receive,/Requested texting · Send and receive/);
  assert.match(receive,/Agent reported · Receive only/);
  assert.match(receive,/differs from the base rule/);
  assert.doesNotMatch(receive,/Missing SMS permissions · send/);
  phone.status.agentTexting="approved";
  assert.match(await text(),/Missing SMS permissions · send/);
  phone.freshness="stale";
  assert.doesNotMatch(await text(),/Agent reported ·/);
});

test("default SMS line guidance applies to outgoing texts only",async()=>{
  const data=contactData(),phone=data.devices.phone12345678;
  phone.textingMode="approved";
  phone.freshness="recent";
  phone.status={revision:data.revision,textingModes:true,parent:false,sms:true,
    smsRead:true,smsReceive:true,smsSend:true,agentTexting:"approved"};
  const text=async()=>(await render(data)).root.textContent;
  assert.match(await text(),/Default SMS line unconfirmed/);
  phone.status.smsLine=false;
  assert.match(await text(),/Choose a default SIM for texts/);
  phone.status.agentTexting="receive";
  assert.doesNotMatch(await text(),/Choose a default SIM/);
  phone.status.agentTexting="approved";
  phone.status.smsLine=true;
  assert.match(await text(),/Default SIM for texts selected/);
  phone.freshness="stale";
  assert.doesNotMatch(await text(),/Default SIM for texts selected/);
});
