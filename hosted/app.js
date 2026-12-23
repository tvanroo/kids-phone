"use strict";
const el = id => document.getElementById(id);
const phone=phoneTools();
const regions=new Intl.DisplayNames(["en"],{type:"region"});
const regionLabel=code=>regions.of(code)+" (+"+phone.getCountryCallingCode(code)+")";
const countries=phone.getCountries().sort((a,b)=>regionLabel(a).localeCompare(regionLabel(b)));
const displayNumber=raw=>{
  if(!raw)return "";
  const parsed=phone.parsePhoneNumberFromString(raw);
  if(!parsed)return raw;
  return homeCountry && parsed.country===homeCountry ? parsed.formatNational() : parsed.formatInternational();
};
function normalizeAddress(raw){
  if(!raw)return "";
  return raw.trim().replace(/\s+/g," ").replace(/,\s*([a-z]{2})\s+(\d{5}(?:-\d{4})?)$/i,(_,st,zip)=>", "+st.toUpperCase()+" "+zip);
}
function formatClock(hhmm){
  if(!hhmm || typeof hhmm!=="string")return "";
  if(state?.timeFormat==="24h")return hhmm;
  const m=/^(\d{2}):(\d{2})$/.exec(hhmm);
  if(!m)return hhmm;
  let h=Number(m[1]);
  const suffix=h>=12?"PM":"AM";
  h=h%12 || 12;
  return h+":"+m[2]+" "+suffix;
}
function timezones(){
  try{ return Intl.supportedValuesOf("timeZone"); }
  catch{ return ["America/Los_Angeles","America/Denver","America/Chicago","America/New_York","America/Anchorage","Pacific/Honolulu","Europe/London","Europe/Paris","Europe/Berlin","Asia/Tokyo","Australia/Sydney","UTC"]; }
}
const browserZone=Intl.DateTimeFormat().resolvedOptions().timeZone || "";
el("timezoneList").replaceChildren(...timezones().map(z=>new Option(z,z)));
let activePair=null, pairTimerId=null;
function clearPairTimer(){if(pairTimerId){clearInterval(pairTimerId);pairTimerId=null;}}
let homeCountry;
function countrySuggestion(contacts){
  const votes=[...new Set(contacts.map(c=>c.number))].map(n=>phone.parsePhoneNumberFromString(n)?.country).filter(Boolean);
  const counts=new Map();
  for(const code of votes)counts.set(code,(counts.get(code)||0)+1);
  return [...counts].find(([,n])=>n>votes.length/2)?.[0];
}
function numberPreview(input){
  const raw=input.value.trim().replace(/^00[ .-]*(?=[1-9])/,"+");
  const parsed=/^\+?[\d ().-]+$/.test(raw) ?
    phone.parsePhoneNumberFromString(raw,{defaultCountry:homeCountry,extract:false}) : null;
  const valid=parsed?.isPossible() && /^\+[1-9]\d{7,14}$/.test(parsed.number);
  const suggested=!state?.contactCountry && (homeCountry || (valid && !state?.contacts?.length && parsed.country));
  const hint=el(input.form.id+"NumberHint");
  const error=raw && !valid ? (homeCountry?"Check the area code and number.":"Include + and the country code or choose a family home country in Setup."):"";
  input.setCustomValidity(error);
  const preview=valid ? ((homeCountry && parsed.country===homeCountry) ? parsed.formatNational() : parsed.formatInternational()) : "";
  hint.textContent=error || [preview?"Will save as "+preview:"",
    suggested?"Will set home country to "+regionLabel(suggested):
    homeCountry?"Home · "+regionLabel(homeCountry):"Include + and the country code"].filter(Boolean).join(" · ");
  return valid?{number:parsed.number,...(suggested?{suggestedCountry:suggested}:{})}:{number:""};
}
function contactFields(form){
  const input=form.elements.number;
  const fields=numberPreview(input);
  if(!input.reportValidity())return null;
  const data={...Object.fromEntries(new FormData(form)),...fields};
  if("name" in data && typeof data.name==="string") data.name=data.name.trim().replace(/\s+/g," ");
  if("address" in data && typeof data.address==="string") data.address=normalizeAddress(data.address);
  return data;
}
for(const form of ["child","person","contact","editContact","setupParent"].map(el)){
  const input=form.elements.number;
  const hint=document.createElement("small");
  hint.id=form.id+"NumberHint";
  input.closest("label").after(hint);
  input.setAttribute("aria-describedby",hint.id);
  input.oninput=()=>numberPreview(input);
  form.addEventListener("reset",()=>queueMicrotask(()=>numberPreview(input)));
}
el("country").replaceChildren(new Option("Choose a country",""),...countries.map(code=>new Option(regionLabel(code),code)));
el("setupCountry").replaceChildren(new Option("Choose a country",""),...countries.map(code=>new Option(regionLabel(code),code)));
el("countryForm").onsubmit=async e=>{
  e.preventDefault();
  if(await send("country",{country:el("country").value}))el("countrySettings").open=false;
};
el("localeForm").onsubmit=async e=>{
  e.preventDefault();
  if(await send("preferences",{timezone:el("timezone").value.trim(),timeFormat:el("timeFormat").value}))
    el("localeSettings").open=false;
};
function renderCountry(s){
  const next=s.contactCountry || countrySuggestion(s.contacts);
  if(homeCountry && homeCountry!==next){
    for(const id of ["child","contact","person","editContact","setupParent"]){
      const input=el(id).elements.number;
      // Preserve the destination of a national number already in progress.
      if(input.value && !input.value.trim().startsWith("+"))input.value=numberPreview(input).number;
    }
  }
  homeCountry=next;
  el("countrySettings").hidden=!s.available || s.role==="viewer";
  el("country").value=homeCountry||"";
  el("countrySummary").textContent=homeCountry?"Home country · "+regionLabel(homeCountry)+(s.contactCountry?"":" · Suggested"):"Choose a family home country";
  el("localeSettings").hidden=!s.available || s.role==="viewer";
  el("timezone").value=s.timezone || browserZone;
  el("timeFormat").value=s.timeFormat || "12h";
  el("localeSummary").textContent="Time zone & clock · "+(s.timezone||browserZone||"Phone local")+" · "+(s.timeFormat==="24h"?"24-hour":"12-hour");
  for(const id of ["child","contact","setupParent"])numberPreview(el(id).elements.number);
}
function renderAddressSuggestions(s){
  const addresses=new Set();
  for(const c of Object.values(s.familyCards||{}))if(c.address)addresses.add(c.address);
  for(const c of s.contacts||[])if(c.address)addresses.add(c.address);
  el("addressSuggestions").replaceChildren(...[...addresses].sort().map(a=>new Option(a,a)));
}
const money = n => "$" + (n / 100).toFixed(2);
const date = n => new Date(n * 1000).toLocaleString();
let state, busy = false, generation = 0, polling = false, dirty = false;
document.addEventListener("input",e=>{if(e.target.closest("#dashboard") && !e.target.closest("#unlock")) dirty=true;});
async function refreshIfChanged(){
  if(!state?.user || document.hidden || busy || polling)return;
  const current=generation;
  polling=true;
  try{
    const response=await fetch("api",{method:"POST",headers:{"Content-Type":"application/json"},
      body:JSON.stringify({op:"read"}),signal:AbortSignal.timeout(6000)});
    if(!response.ok)throw Error();
    const next=await response.json();
    if(current!==generation)return;
    if(next.user!==state.user || next.role!==state.role){
      el("dashboard").hidden=true;
      el("confirm").close();
      location.reload();
      return;
    }
    const pairings=s=>JSON.stringify(Object.entries(s.phones).map(([id,d])=>[id,d.child,d.confirmed]));
    const changed=pairings(next)!==pairings(state) ||
      ["familyCards","revision","available","members","suggestions","unlocks","unlockApprovals","scheduleRequests","plan","linkStatus"]
      .some(field=>JSON.stringify(next[field])!==JSON.stringify(state[field]));
    el("activity").textContent="";
    // Keep delivery feedback current even while the parent is typing.
    // Never refresh the form or advance its revision behind their back.
    refreshReports(next);
    if(!changed)return;
    const checkedIn=activePair && Object.entries(next.phones).some(([id,d])=>
      !state.phones[id] && !d.confirmed && d.child===activePair.child);
    if(checkedIn){
      activePair=null;
      clearPairTimer();
      state=next;
      render(state);
      return;
    }
    const awaitingScan=!!activePair && Date.now()<activePair.expiresAt*1000;
    if(dirty || el("unlock").open || el("network").open || el("builder").open || el("editor").open || el("contactEditor").open || el("confirm").open || !el("notice").hidden || !el("rules").hidden ||
       el("linkCode").textContent || awaitingScan){
      el("activity").textContent="Family activity changed. Refresh status after saving your work.";
      return;
    }
    state=next;
    render(state);
  }catch{
    if(current===generation){
      refreshReports(null);
      el("activity").textContent="Connection unavailable. Phone status cannot be verified.";
    }
  }finally{polling=false;}
}
setInterval(refreshIfChanged,5000);
document.addEventListener("visibilitychange",refreshIfChanged);
window.addEventListener("pageshow",refreshIfChanged);

function tab(name) {
  for (const button of document.querySelectorAll("[data-tab]")) {
    const selected = button.dataset.tab === name;
    el(button.dataset.tab).hidden = !selected;
    button.setAttribute("aria-current", String(selected));
  }
}
for (const button of document.querySelectorAll("[data-tab]")) {
  button.onclick = () => tab(button.dataset.tab);
}
function render(s) {
  const p = s.plan;
  el("welcome").hidden = !!p;
  el("dashboard").hidden = !p;
  if (!p) {
    if (el("account").textContent) location.reload();
    return;
  }
  const owner = s.role==="owner";
  el("integrations").hidden=!owner;
  el("linkStatus").textContent="Home Assistant · "+s.linkStatus;
  el("link").hidden=!s.available || s.linkStatus!=="off";
  el("unlink").hidden=s.linkStatus==="off";
  el("linkCode").textContent=s.linkCode || "";
  delete s.linkCode;
  el("account").textContent=s.user+" · "+s.role;
  for(const id of ["parents","billing"]) document.querySelector('[data-tab="'+id+'"]').hidden=!owner;
  el("notice").hidden=!(s.recovery || s.invitation);
  el("once").textContent=s.recovery || s.invitation || "";
  el("instructions").textContent=s.invitation?"Share this one-use code privately with the invited parent. It expires in 24 hours.":
    "Save your one-use recovery code now. We cannot show it again.";
  delete s.recovery;
  delete s.invitation;
  el("members").replaceChildren();
  for (const [name,role,expires] of s.members || []) {
    const row=document.createElement("article");
    row.textContent=name+" · "+role+(expires?" · invitation pending ":" ");
    if(!expires && role!=="viewer" && s.available)
      control(row,"Edit contact",()=>editPerson("parent:"+name));
    if(role!=="owner"){
      const remove=document.createElement("button");
      remove.textContent=expires?"Revoke invitation":"Remove access";
      remove.onclick=()=>confirmAction("Remove "+name+"?","This ends access immediately and removes their linked family contact and number.","Remove",()=>send("remove",{name}));
      row.append(remove);
    }
    el("members").append(row);
  }
  const trial = p.kind === "trial";
  const end = date(p.end);
  const summary = !owner ? (s.available?"Family access active":"Cloud access ended") : !s.available ? "Cloud access ended. You can still export your data." :
    trial ? "Free trial ends " + end + ". No automatic charge." :
    (p.renew ? "Renews for " + money(s.price) + " on " : "Renewal off. Access ends ") + end + ".";
  el("status").textContent = el("term").textContent = summary;
  if(owner){
  el("deleteFamily").hidden=s.available && !trial;
  el("subscribe").hidden = !trial;
  el("stop").hidden = !s.available || !p.renew;
  el("cancel").hidden = !s.available || trial;
  el("value").textContent = p.cancelled !== null ? "Simulated refund issued · " + money(p.returned) :
    trial ? "No card on file." : s.available ? "Refund if you cancel now · " + money(s.quote) : "";
  }
  renderCountry(s);
  renderAddressSuggestions(s);
  const kids = Object.keys(s.children);
  const onboarding = owner && s.available && !kids.length;
  el("setup").hidden = !onboarding;
  el("childHeading").textContent = onboarding ? "Step 2 · Add a child" : "Add a child";
  if(onboarding){
    el("setupCountry").value = homeCountry || "";
    el("setupTimezone").value = s.timezone || browserZone;
    el("setupTimeFormat").value = s.timeFormat || "12h";
    const own=s.familyCards?.["parent:"+s.user];
    if(own){
      if(!el("setupParent").contains(document.activeElement) && !dirty){
        el("setupParent").elements.name.value=own.name;
        el("setupParent").elements.number.value=displayNumber(own.number);
      }
      numberPreview(el("setupParent").elements.number);
      el("setupParentStatus").textContent=own.number ?
        "Saved · "+own.name+" · "+displayNumber(own.number) :
        "Add your name and phone number so your child can reach you.";
    }
    el("setupMembers").replaceChildren();
    for(const [name,role,expires] of (s.members||[]).filter(([n,r])=>r!=="owner")){
      const row=append(el("setupMembers"),"article",name+" · "+role+(expires?" · invitation pending ":" "));
      control(row,expires?"Revoke invitation":"Remove access",()=>confirmAction("Remove "+name+"?",
        "This ends access immediately and removes their linked family contact and number.","Remove",()=>send("remove",{name})));
    }
  }
  el("restore").hidden = !owner || !s.available || !s.canRestore;
  el("restoreHelp").hidden = !owner || !s.available || s.canRestore;
  el("child").hidden = !s.available || s.role==="viewer";
  el("contact").hidden = !s.available || s.role==="viewer" || !kids.length;
  el("empty").hidden = !!kids.length || !s.available;
  const previousScope=el("scope").value;
  el("profiles").replaceChildren(...s.profiles.map(name => new Option(name,name)));
  el("scope").replaceChildren(new Option("Whole family",""), ...kids.map(k=>new Option(k+" only",k)));
  if(kids.includes(previousScope))el("scope").value=previousScope;
  function cards(id, rows) {
    el(id).replaceChildren(...rows.map(text => {
      const card = document.createElement("article");
      card.textContent = text;
      return card;
    }));
  }
  renderContactSync(s);
  familyControls(s,kids);
  renderStudio(s);
  const linked=new Set();
  el("familyBook").replaceChildren();
  for(const [key,c] of Object.entries(s.familyCards)){
    if(c.id)linked.add(c.id);
    const child=key.startsWith("child:");
    const row=append(el("familyBook"),"article","");
    append(row,"small",child?"CHILD":key.startsWith("saved:")?"RESTORED CONTACT":"PARENT");
    append(row,"h2",c.name);
    append(row,"p",[displayNumber(c.number),c.email,c.address].filter(Boolean).join(" · ") || "No contact details yet");
    if(s.available && (owner || s.role==="parent" && (child || key==="parent:"+s.user)))
      control(row,"Edit contact",()=>editPerson(key));
    if(owner && s.available && key.startsWith("saved:"))
      control(row,"Remove contact",()=>confirmAction("Remove "+c.name+"?",
        "This also removes family texting approval for this number.","Remove",()=>send("removeSaved",{saved:key.slice(6)})));
  }
  el("book").replaceChildren();
  for(const c of s.contacts){
    if(linked.has(c.id))continue;
    const row=append(el("book"),"article","");
    const scope=c.child?c.child+" only":"Whole family";
    append(row,"small",scope);
    append(row,"h2",c.name);
    append(row,"p",[displayNumber(c.number),c.address].filter(Boolean).join(" · "));
    if(!s.available || s.role==="viewer")continue;
    control(row,"Edit contact",()=>editContact(c,s.revision));
    control(row,"Remove contact",()=>confirmAction("Remove "+c.name+"?",
      scope+" · "+displayNumber(c.number)+". This removes the contact and texting approval from this list after phones sync.",
      "Remove",()=>send("removeContact",{id:c.id,revision:s.revision})));
  }
  cards("history",(s.events||[]).slice().reverse().map(([event,cents,when])=>
    date(when)+" · "+event+(cents ? " · "+money(cents) : "")));
}
async function send(op, fields={}) {
  if (busy) return;
  busy = true;
  const pending=[...document.querySelectorAll("button:enabled")];
  for(const button of pending) button.disabled=true;
  document.body.setAttribute("aria-busy","true");
  generation++;
  el("error").textContent = "";
  try {
    const response = await fetch("api",{method:"POST",headers:{"Content-Type":"application/json"},
      body:JSON.stringify({op,period:state?.plan?.id,revision:state?.revision,...fields})});
    if (!response.ok) throw Error();
    state = await response.json();
    dirty=false;
    el("activity").textContent="";
    render(state);
    return true;
  } catch {
    el("error").textContent = op==="scheduleDecision" ?
      "Decision unconfirmed. Refresh to check for an expired request, policy change or another parent’s reply." :
      op==="parentAccess" ?
      "Approval wasn’t confirmed. Refresh to check the request, then verify your passphrase. Requests expire after two minutes." :
      ["register","join","login","recover"].includes(op) ?
      "Check your username, passphrase and any code. After five failed attempts, wait five minutes." : ["child","editChild","parentContact","contact"].includes(op) ? "Check for a duplicate name or number. Use a valid email and include the country code with the phone number." :
      "Couldn’t confirm this change. Refresh to check the latest status before trying again.";
    return false;
  } finally {
    for(const button of pending)button.disabled=false;
    document.body.removeAttribute("aria-busy");
    busy=false;
  }
}
function confirmAction(title,detail,label,action) {
  el("title").textContent=title;
  el("detail").textContent=detail;
  el("yes").textContent=label;
  el("yes").onclick=()=>{el("confirm").close();action();};
  el("confirm").showModal();
}
el("no").onclick=()=>el("confirm").close();
el("access").onsubmit=async e=>{
  e.preventDefault();
  if(await send(e.submitter.value,Object.fromEntries(new FormData(el("access"))))) el("access").reset();
};
el("invite").onsubmit=async e=>{
  e.preventDefault();
  if(await send("invite",Object.fromEntries(new FormData(el("invite"))))) el("invite").reset();
};
el("setupLocale").onsubmit=async e=>{
  e.preventDefault();
  const payload={timezone:el("setupTimezone").value.trim(),timeFormat:el("setupTimeFormat").value};
  if(el("setupCountry").value)payload.country=el("setupCountry").value;
  await send("preferences",payload);
};
el("setupParent").onsubmit=async e=>{
  e.preventDefault();
  const data=contactFields(e.target);
  if(data)await send("parentContact",{...data,parent:state.user});
};
el("setupInvite").onsubmit=async e=>{
  e.preventDefault();
  if(await send("invite",Object.fromEntries(new FormData(el("setupInvite"))))) el("setupInvite").reset();
};
el("setupContinue").onclick=()=>{
  el("child").scrollIntoView({behavior:"smooth",block:"start"});
  el("child").elements.name.focus();
};
el("hide").onclick=()=>{el("notice").hidden=true; el("once").textContent="";};
el("logout").onclick=()=>send("logout");
el("child").onsubmit=async e=>{
  e.preventDefault();
  const fields=contactFields(e.target);
  if(fields && await send("child",fields))el("child").reset();
};
el("contact").onsubmit=async e=>{
  e.preventDefault();
  const child=el("scope").value;
  const fields=contactFields(e.target);
  if(fields && await send("contact",{...fields,
    family:!child,child:child || Object.keys(state.children)[0]})) el("contact").reset();
};
el("subscribe").onclick=()=>confirmAction("Start annual billing?",
  "The trial ends now. Simulate $19.99 today and every year until you turn off renewal. Cancel anytime for a refund of unused time.",
  "Simulate $19.99 payment",()=>send("subscribe",{acceptAnnual:true}));
el("stop").onclick=()=>send("stop_renewal");
el("cancel").onclick=async()=>{
  if(!await send("read") || !state.available) return;
  const quote=state.quote;
  confirmAction("Cancel your subscription?",
    "Cloud access ends immediately. Saved phone rules stay in place. Your simulated refund is "+money(quote)+".",
    "Cancel and refund "+money(quote),async()=>{
      if(!await send("cancel",{quote})) {
        await send("read");
        el("error").textContent="Check your subscription status and current refund before retrying.";
      }
    });
};
el("export").onclick=async()=>{
  if(!await send("export",{archivePhrase:el("archivePhrase").value}) || !state.action?.archive)return;
  el("archivePhrase").value="";
  const archive=state.action.archive;
  delete state.action.archive;
  const link=document.createElement("a");
  link.href=URL.createObjectURL(new Blob([archive],{type:"application/octet-stream"}));
  link.download="family.kpf";
  link.click();
  setTimeout(()=>URL.revokeObjectURL(link.href),1000);
};
el("import").onclick=async()=>{
  const file=el("archive").files[0];
  if(!file || file.size>1450000){el("error").textContent="Choose a Kids Phone backup under 1.45 MB.";return;}
  if(await send("import",{archive:await file.text(),archivePhrase:el("archivePhrase").value})){
    el("archivePhrase").value="";
    el("archive").value="";
    tab("family");
  }
};
tab("family");
send("read");

function append(parent,kind,text){
  const node=document.createElement(kind);
  node.textContent=text;
  parent.append(node);
  return node;
}
function control(parent,text,action){
  const button=append(parent,"button",text);
  button.type="button";
  button.onclick=action;
}
const networkReport={
  pending:"Network · Waiting for a current phone report",
  ordinary:"Network · Ordinary installs cannot enforce DNS or VPN lockdown.",
  unknown:"Network · Incomplete report. Update the Agent and sync.",
  setup:"Network · Setup needed. Open parent mode on this phone to apply network settings.",
  review:"Network · Check the saved setup in parent mode. Managed kids mode pauses apps until settings match or a parent restores them.",
  matched:"Network · Android settings match. Test connectivity and filtering on the phone."
};
function editNetwork(child){
  const dialog=el("network"), provider=el("resolver"), host=el("dnsHost"), vpn=el("vpnPackage");
  const {dns,vpn:pkg}=state.rules[child];
  const custom=Object.hasOwn(state.children[child].overrides,"dns");
  el("networkTitle").textContent=child+" · All phones";
  el("networkError").textContent="";
  provider.value=!custom?"":[...provider.options].some(o=>o.value===dns)?dns:"custom";
  host.value=provider.value==="custom"?dns:"";
  vpn.value=pkg;
  el("vpnOptions").open=!!pkg;
  function update(){
    const inherit=!provider.value;
    el("customResolver").hidden=provider.value!=="custom";
    host.required=provider.value==="custom";
    el("vpnOptions").hidden=inherit;
    el("dnsHint").textContent=inherit?"Cloudflare Families blocks malware and adult content. No managed VPN. Choose a provider to customize this setup.":
      provider.value==="custom"?"Enter the DNS over TLS hostname from your provider. Keep passwords and keys out of this field.":provider.value;
  }
  provider.onchange=update;
  update();
  el("networkForm").onsubmit=async event=>{
    event.preventDefault();
    const dns=provider.value==="custom"?host.value.trim().toLowerCase():provider.value;
    const fields=provider.value?{child,dns,vpn:vpn.value.trim()}:{child,inherit:true};
    if(await send("network",fields))dialog.close();
    else el("networkError").textContent="Check the hostname and optional VPN package name. If someone else edited this profile, close and refresh before retrying.";
  };
  dialog.onclose=()=>{dirty=false;host.value="";vpn.value="";};
  el("cancelNetwork").onclick=()=>dialog.close();
  dialog.showModal();
}
function parentTimers(card,child,s){
  const defaults=s.rules[child].parentDefaults;
  const overrides=s.children[child].overrides;
  const section=append(card,"details","");
  const online=overrides.onlineMinutes??defaults.onlineMinutes;
  const offline=overrides.offlineMinutes??defaults.offlineMinutes;
  append(section,"summary","Parent mode · "+online+" min online · "+offline+" min offline");
  const form=append(section,"form","");
  append(form,"p","Online sets the longest session a parent can approve. Offline sets the session after a recovery PIN or password. Use 1–1440 minutes or leave blank for the profile default.");
  for(const [key,label] of [["onlineMinutes","Online maximum"],["offlineMinutes","Offline duration"]]){
    const field=append(form,"label",label+" (minutes)");
    const input=append(field,"input","");
    Object.assign(input,{name:key,type:"number",min:"1",max:"1440",step:"1",
      placeholder:"Profile · "+defaults[key],value:overrides[key]??""});
  }
  append(form,"small","A shorter maximum cancels longer approvals awaiting use. Sessions already open keep their original deadline.");
  append(form,"button","Save parent timers").type="submit";
  form.onsubmit=async event=>{
    event.preventDefault();
    const changes=Object.fromEntries([...new FormData(form)].map(([key,value])=>[key,value===""?null:Number(value)]));
    await send("rules",{child,changes,revision:s.revision});
  };
}

function editRules(child,rules){
  const form=el("rules");
  form.hidden=false;
  el("ruleTitle").textContent=child+" · Daily routine";
  const apps={...rules.apps};
  for(const name of ["texting","weekdayStart","weekendStart","end"]) form.elements[name].value=rules[name];
  el("package").value="";
  el("appList").replaceChildren();
  for(const [pkg,mode] of Object.entries(apps)){
    const row=append(el("appList"),"div",pkg+" · "+mode+" ");
    control(row,"Remove",()=>{delete apps[pkg];row.remove();});
  }
  form.onsubmit=e=>{
    e.preventDefault();
    const changes=Object.fromEntries(new FormData(form));
    const pkg=el("package").value.trim();
    changes.apps=pkg?{...apps,[pkg]:el("mode").value}:apps;
    send("rules",{child,changes});
  };
  form.scrollIntoView({block:"start"});
}
el("closeRules").onclick=()=>el("rules").hidden=true;
el("refresh").onclick=()=>send("read");
el("cancelUnlock").onclick=()=>el("unlock").close();
el("unlock").onclose=()=>{
  el("unlockForm").reset();
  el("unlockForm").onsubmit=null;
};
function accessRequest(request,item){
  const row=append(el("pending"),"article","");
  const phone=item.child+" · Phone "+item.device.slice(-6);
  append(row,"h2",phone+" wants parent mode");
  append(row,"p","Request expires at "+new Date(item.until*1000).toLocaleTimeString()+". Only approve while holding this phone.");
  const fields={request,...item};
  control(row,"Review parent access",()=>{
    el("unlockDetail").textContent=phone+". Anyone holding this phone could see private messages and change settings. After approval, tap Check approval on the phone.";
    el("unlockMinutes").max=item.minutes;
    el("unlockMinutes").value=Math.min(item.minutes,15);
    el("unlockForm").onsubmit=async event=>{
      event.preventDefault();
      const phrase=el("unlockPhrase").value;
      const minutes=el("unlockMinutes").valueAsNumber;
      el("unlockPhrase").value="";
      el("unlock").close();
      if(await send("parentAccess",{...fields,approve:true,minutes,phrase}))
        el("activity").textContent="Approved. Tap Check approval on "+phone+" before the request expires.";
    };
    el("unlock").showModal();
  });
  control(row,"Decline parent access",()=>send("parentAccess",{...fields,approve:false}));
}
const phoneReports=new Map();
function phoneReport(card,s,device,d){
  append(card,"p",device.slice(-6)+" · "+d.status);
  if(d.confirmed){
    if(s.rules[d.child]?.breaks?.length && d.scheduleBreaks!==true)
      append(card,"p","Weekly breaks unconfirmed. Update both Kids Phone apps and sync before relying on breaks.").className="warning";
    if(s.rules[d.child]?.scheduleRequest?.enabled && d.scheduleExceptions!==true)
      append(card,"p","Schedule requests unconfirmed. Update both Kids Phone apps and sync.").className="warning";
    const dialer=d.settingsReceipt==="current"?d.dialerReady:null;
    const note=append(card,"p",dialer===false?
      "Check calling before handoff. Review the default Phone app, outgoing call restrictions and kiosk access.":
      dialer===true?"Dialer checks passed. Verify calls on the phone.":
      "Dialer access unconfirmed. Update the Agent and sync.");
    if(dialer===false)note.className="warning";
  }
  if(Object.hasOwn(d,"phoneStateAccess")){
    const access=d.settingsReceipt==="current"?d.phoneStateAccess:null;
    if(access===false)
      append(card,"p","Incoming calls may be hidden in kiosk mode. In parent mode, allow Phone access for the Agent and test a call.").className="warning";
    else append(card,"small",access===true?"Agent Phone permission granted. Test incoming calls before handoff.":"Incoming call permission unconfirmed. Update the Agent and sync.");
  }
  if(d.timerAccess===false){
    const warning=append(card,"p","Alarms & reminders are off. Temporary apps and schedule exceptions need this permission. Automatic return to kids mode may be late. In parent mode, enable Alarms & reminders for Kids Phone Agent, then sync.");
    warning.className="warning";
  }else if(d.timerAccess===null){
    append(card,"p","Timer access unconfirmed. Sync the Agent to check Alarms & reminders.");
  }
  if(d.network){
    const notice=append(card,"p",networkReport[d.network]);
    if(d.network==="review" || d.network==="setup")notice.className="warning";
  }
  if(d.smsAccess){
    const access=d.smsAccess;
    const modes={approved:"Send and receive",receive:"Receive only",off:"Off"};
    const mode=Object.hasOwn(modes,d.agentTexting)?d.agentTexting:null;
    if(mode)append(card,"p","Agent reported · "+modes[mode]);
    else if(d.settingsReceipt==="current" && d.status!=="Parent mode")
      append(card,"p","Texting mode unconfirmed. Update both apps and sync.");
    const detail=append(card,"details","");
    detail.dataset.report="sms";
    const state=access.sms===false?"Kids Phone isn’t the default":
      access.sms!==true?"Awaiting phone report":
      access.smsRead!==true || access.smsReceive!==true?"Inbox access incomplete":
      mode==="receive" || mode==="off"?"Inbox permissions reported":
      access.smsSend===true && access.smsLine===false?"Read only · Choose a default SIM for texts":
      access.smsSend===true && access.smsLine!==true?"Default SMS line unconfirmed":
      access.smsSend===true?"Default app, permissions and line reported":
      access.smsSend===false?"Sending permission missing":"Sending permission unconfirmed";
    append(detail,"summary","SMS · "+state);
    const labels={sms:"Kids Phone is the default SMS app",smsRead:"Read",smsReceive:"Receive",smsSend:"Send",smsLine:"Default SIM for texts selected"};
    for(const [key,label] of Object.entries(labels)){
      append(detail,"p",label+" — "+(access[key]===true?"Yes":access[key]===false?"No":"Unknown"));
    }
    if(access.sms===true && mode!=="off" && mode!=="receive" && access.smsSend===true){
      if(access.smsLine===false)append(detail,"p","Choose the default SIM for texts in Android settings in parent mode. Reopen Messages and sync.");
      else if(access.smsLine!==true)append(detail,"p","Update both Kids Phone apps and sync to check the default SMS line.");
    }
    if(mode==="off" || mode==="receive")
      append(detail,"p","This mode does not require sending permission. Read and receive access are still needed to retain private messages for parent review.");
    if(mode)append(detail,"p","The Agent selected this mode at the last sync. A schedule can change it. Check the phone before handoff.");
    append(detail,"p",access.sms===false?
      "Kids Phone cannot filter alerts from another messaging app.":
      "These are Android permissions. Contacts and Messages policies control who can text and how. Carrier delivery is unverified.");
  }
  if(d.studioStatus){
    const report=append(card,"details","");
    report.dataset.report="apps";
    append(report,"summary","Last phone report · "+d.studioStatus.period);
    const checks={
      both:"Uninstall and force stop blocked",
      removalBlocked:"Uninstall blocked",
      controlOnly:"Uninstall still allowed",
      controlMissing:"Force stop still allowed",
      removalOpen:"Uninstall still allowed",
      suspended:"Suspended by Android",
      notSuspended:"Android has not suspended this app",
      parent:"Parent mode active",
      limited:"Managed kiosk needed for app protection",
      unknown:"Could not check app protection"
    };
    for(const [pkg,status] of Object.entries(d.studioStatus.apps)){
      const text={installed:"Installed",available:"Available to add",missing:"Needs installation",requested:"Child requested installation",paused:"Outside current list",
        locationDenied:"Installed · Location off. Review location permission on the phone in parent mode.",
        locationLimited:"Installed · Location only while open. Review background location in parent mode.",
        locationGranted:"Installed · Location permission granted"}[status];
      const code=d.studioStatus.checks?.[pkg];
      const line=append(report,"p",[(s.catalog[pkg]||pkg),text,checks[code]].filter(Boolean).join(" · "));
      if(["controlOnly","controlMissing","removalOpen","notSuspended","unknown"].includes(code)){
        line.className="warning";
        report.open=true;
      }
      if(status==="requested"||status==="missing"){
        report.open=true;
        append(report,"p","Open parent mode on the phone, select the Google Play listing and verify the publisher before installing. Sync to check installation.");
      }
    }
  }
}

function refreshReports(snapshot){
  for(const [id,{region,child,confirmed}] of phoneReports){
    const phone=snapshot?.phones?.[id];
    const box=document.createDocumentFragment();
    if(!snapshot)append(box,"p",id.slice(-6)+" · Phone status unavailable");
    else if(phone?.child!==child || phone.confirmed!==confirmed)
      append(box,"p","Pairing changed. Refresh to check this phone.");
    else phoneReport(box,snapshot,id,phone);
    if(region.textContent===box.textContent)continue;
    for(const detail of region.querySelectorAll("details[open]")){
      const updated=box.querySelector('details[data-report="'+detail.dataset.report+'"]');
      if(updated)updated.open=true;
    }
    region.replaceChildren(box);
  }
  if(snapshot)renderContactSync(snapshot);
  else if(phoneReports.size)el("contactSync").textContent="Phone reports unavailable. Check the connection.";
}

function familyControls(s,kids){
  phoneReports.clear();
  el("rules").hidden=true;
  const edit=s.available && s.role!=="viewer";
  const owner=edit && s.role==="owner";
  el("pending").replaceChildren();
  if(edit) for(const [request,item] of Object.entries(s.scheduleRequests||{}))scheduleReview(s,request,item);
  if(edit) for(const [request,item] of Object.entries(s.unlocks||{}))accessRequest(request,item);
  if(edit) for(const [request,item] of Object.entries(s.unlockApprovals||{})){
    const row=append(el("pending"),"article","");
    const phone=item.child+" · Phone "+item.device.slice(-6);
    append(row,"h2",phone+" · Parent mode approved for "+item.minutes+" min");
    append(row,"p","Tap Check approval on the phone by "+new Date(item.until*1000).toLocaleTimeString()+".");
    control(row,"Withdraw approval",()=>confirmAction("Withdraw approval for "+phone+"?",
      "Stops future checks. It cannot close a session or recall an approval already sent. Check the phone and return to kids mode if needed.",
      "Withdraw",()=>send("withdrawAccess",{request,...item})));
  }
  if(edit) for(const [request,c] of Object.entries(s.suggestions)){
    const row=append(el("pending"),"article","");
    append(row,"h2",c.child+" wants to add "+c.name);
    append(row,"p",displayNumber(c.number)+" "+c.address);
    const groups=append(row,"details","");
    append(groups,"summary","Choose groups for "+c.child+" (optional)");
    append(groups,"p","Family approval shares this contact with all children. These groups apply only to "+c.child+".");
    const boxes=s.groups.map(name=>[name,checkBox(groups,name,false)]);
    for(const [choice,label] of [["child","Approve for "+c.child],["family","Approve for family"],["decline","Decline"]])
      control(row,label,()=>send("review",{request,choice,
        groups:choice==="decline"?[]:boxes.filter(([,box])=>box.checked).map(([name])=>name)}));
  }
  if(s.action?.qr){
    activePair={child:s.action.child,qr:s.action.qr,expiresAt:s.action.expiresAt || Math.floor(Date.now()/1000)+180};
  }
  el("people").replaceChildren();
  if(activePair && Object.entries(s.phones).some(([,d])=>!d.confirmed && d.child===activePair.child)){
    activePair=null;
    clearPairTimer();
  }
  if(activePair){
    const box=append(el("people"),"article","");
    box.className="pairBox";
    append(box,"h2","Connect a phone for "+activePair.child);
    append(box,"p","In Kids Phone Agent, save a recovery PIN, tap Unlock offline, then tap Scan pairing QR. Scan before the timer expires, then enter the 8-digit code shown on the phone.");
    const timer=append(box,"p","");
    timer.className="pairTimer";
    const img=append(box,"img","");
    img.src=activePair.qr;
    img.alt="Pairing QR for Kids Phone Agent";
    const regen=append(box,"button","Generate new QR");
    regen.type="button";
    regen.hidden=true;
    const updateTimer=()=>{
      if(!activePair)return clearPairTimer();
      const left=Math.max(0,Math.ceil(activePair.expiresAt-Date.now()/1000));
      if(left>0){
        const m=Math.floor(left/60),sec=String(left%60).padStart(2,"0");
        timer.textContent="QR expires in "+m+":"+sec;
        timer.className="pairTimer";
        img.hidden=false;
        regen.hidden=true;
      }else{
        timer.textContent="This QR code expired. Generate a new QR to pair.";
        timer.className="pairTimer expired";
        img.hidden=true;
        regen.hidden=false;
        clearPairTimer();
      }
    };
    const targetChild=activePair.child;
    regen.onclick=()=>{activePair=null;clearPairTimer();send("pair",{child:targetChild});};
    clearPairTimer();
    updateTimer();
    pairTimerId=setInterval(updateTimer,1000);
    const cancel=append(box,"button","Cancel pairing");
    cancel.type="button";
    cancel.className="quiet";
    cancel.onclick=()=>{activePair=null;clearPairTimer();render(state);};
  }
  if(s.action?.ok===false)append(el("people"),"p","Incorrect confirmation. Attempts left "+s.action.remaining);
  for(const child of kids){
    const card=append(el("people"),"article","");
    append(card,"h2",child);
    append(card,"p",s.children[child].profile+" · Bedtime "+formatClock(s.rules[child].end));
    const phones=Object.entries(s.phones).filter(([,d])=>d.child===child);
    if(!phones.length)append(card,"p","No phone paired");
    for(const [device,d] of phones){
      const region=append(card,"div","");
      phoneReports.set(device,{region,child,confirmed:d.confirmed});
      phoneReport(region,s,device,d);
      if(!owner) continue;
      if(!d.confirmed){
        const row=append(card,"div","");
        row.className="pairCodeRow";
        const code=append(append(row,"label","Code on phone"),"input","");
        code.inputMode="numeric";
        code.maxLength=12;
        code.placeholder="1234 5678";
        code.autocomplete="off";
        control(row,"Confirm phone",()=>send("confirm",{device,confirmation:code.value.replace(/[\s-]+/g,"")}));
      }
      const actions=append(card,"div","");
      actions.className="phoneActions";
      control(actions,"Disconnect",()=>confirmAction("Disconnect phone?","Locally saved settings will remain.","Disconnect",()=>send("revoke",{device})));
    }
    assignmentCard(card,s,child,edit);
    weeklyBreaks(card,s,child,edit);
    if(edit && s.rules[child].scheduleRequest) scheduleOptions(card,s,child);
    if(edit)control(card,"Network protection",()=>editNetwork(child));
    if(edit)control(card,"Edit child",()=>editPerson("child:"+child));
    if(edit){
      const advanced=append(card,"details","");
      append(advanced,"summary","Advanced");
      append(advanced,"p","Original app and texting rules apply where no policy replaces them.");
      control(advanced,"Edit rules",()=>editRules(child,s.rules[child]));
      parentTimers(advanced,child,s);
    }
    if(owner && s.enrollment) control(card,"Pair test phone",()=>send("pair",{child}));
    if(owner){
      const remove=append(card,"button","Delete child");
      remove.className="danger";
      remove.onclick=()=>confirmAction("Delete "+child+"?",
        "This permanently removes their profile, family contact, private contacts and requests. "+
        "Other family contacts stay. Paired phones ("+phones.length+") will disconnect and keep their last saved settings. This does not wipe a phone.",
        "Delete permanently",()=>send("deleteChild",{child}));
    }
  }
}

el("link").onclick=()=>send("link");
el("unlink").onclick=()=>send("unlink");

el("erase").onclick=()=>confirmAction("Delete this staging household?","This permanently removes access for all parents.","Delete permanently",()=>{
  send("erase",{phrase:el("verifyOwner").value});
  el("verifyOwner").value="";
});

function editPerson(key){
  const dialog=el("editor"), form=el("person"), card=state.familyCards[key];
  const child=key.startsWith("child:"), original=key.slice(key.indexOf(":")+1);
  el("editError").textContent="";
  const saved=key.startsWith("saved:");
  el("editorTitle").textContent=child?"Edit child":saved?"Edit restored contact":"Edit parent contact";
  for(const field of ["name","number","email","address"])form.elements[field].value=card[field];
  form.elements.number.value=displayNumber(card.number);
  numberPreview(form.elements.number);
  el("profileLabel").hidden=el("keepOverrides").hidden=!child;
  const profile=form.elements.profile;
  profile.disabled=!child;
  profile.replaceChildren(...state.profiles.map(name=>new Option(name,name)));
  if(child)profile.value=state.children[original].profile;
  form.onsubmit=async e=>{
    e.preventDefault();
    const data=contactFields(form);
    if(!data)return;
    const op=child?"editChild":saved?"editSaved":"parentContact";
    if(await send(op,{...data,[child?"child":saved?"saved":"parent"]:original})){
      dialog.close();
    }else el("editError").textContent=el("error").textContent;
  };
  el("cancelEdit").onclick=()=>dialog.close();
  dialog.showModal();
}

function renderContactSync(s){
  const region=el("contactSync");
  const box=document.createDocumentFragment();
  contactSyncDetails(box,s);
  // Avoid repeating an unchanged announcement on every background poll.
  if(region.textContent!==box.textContent)region.replaceChildren(box);
}
function contactSyncDetails(box,s){
  const phones=Object.entries(s.phones).filter(([,d])=>d.confirmed);
  if(!phones.length)return;
  const pending=phones.filter(([,d])=>d.settingsReceipt!=="current");
  if(!pending.length){
    append(box,"p",phones.length===1?"Phone reported the latest settings.":"All "+phones.length+" phones reported the latest settings.");
    return;
  }
  const card=append(box,"article","");
  append(card,"strong","Waiting for "+pending.length+(pending.length===1?" phone":" phones"));
  const labels={pending:"Still reporting earlier settings",missing:"No settings report yet",
    stale:"No recent settings report",hold:"Recovery required"};
  for(const [id,d] of pending)
    append(card,"p",d.child+" · "+id.slice(-6)+" · "+(labels[d.settingsReceipt]||"Receipt unconfirmed"));
  append(card,"p","A phone may still use earlier texting rules. Open Kids Phone with an internet connection to check for updates.");
}

function editContact(contact,revision){
  const dialog=el("contactEditor"), form=el("editContact"), error=el("contactError");
  error.textContent="";
  const scope=form.elements.scope;
  const children=contact.child?[contact.child]:Object.keys(state.children);
  scope.replaceChildren(new Option("Whole family",""),...children.map(name=>new Option(name+" only",name)));
  scope.value=contact.child || "";
  form.elements.name.value=contact.name;
  form.elements.number.value=displayNumber(contact.number);
  form.elements.address.value=contact.address;
  numberPreview(form.elements.number);
  form.onsubmit=async e=>{
    e.preventDefault();
    const fields=contactFields(form);
    if(!fields)return;
    fields.scope=fields.scope || null;
    const save=async()=>{
      if(await send("editContact",{...fields,id:contact.id,revision}))dialog.close();
      else error.textContent="Check for a duplicate number. If someone else made changes, refresh and try again.";
    };
    const changes=[];
    if(fields.number!==contact.number)
      changes.push("Replace "+displayNumber(contact.number)+" with "+displayNumber(fields.number)+". The new number is approved without any groups.");
    if(fields.scope!==contact.child)
      changes.push(fields.scope?"Only "+fields.scope+" will keep this contact. Other children lose access after sync.":
        "All children will see the name, number and address. Policies allowing family contacts may now allow texting.");
    if(changes.length)confirmAction("Update access for "+fields.name+"?",changes.join(" "),"Update access",save);
    else await save();
  };
  el("cancelContact").onclick=()=>dialog.close();
  dialog.showModal();
}

function weeklyBreaks(card,s,child,edit){
  const saved=s.rules[child].breaks||[];
  if(!edit && !saved.length)return;
  const days=["Mon","Tue","Wed","Thu","Fri","Sat","Sun"];
  const area=append(card,"details","");
  append(area,"summary","Weekly app breaks · "+(saved.length||"Off"));
  append(area,"p","Pause apps children can open, including required apps, in the phone’s local time. Calls and hidden background apps stay available. On ordinary installs, only launcher shortcuts pause. Add up to 14 breaks. Remove all and save to turn breaks off.");
  if(!edit){
    for(const item of saved)append(area,"p",item.days.map(day=>days[day-1]).join(", ")+" · "+item.start+"–"+item.end);
    return;
  }
  const form=append(area,"form","");
  form.className="breakEditor";
  const list=append(form,"div","");
  const error=append(form,"p","");
  error.setAttribute("role","alert");
  const add=append(form,"button","Add break");
  add.type="button";
  add.className="quiet";
  append(form,"button","Save breaks");
  const rows=[];
  function update(){
    rows.forEach(({title},i)=>title.textContent="Break "+(i+1));
    add.disabled=rows.length>=14;
    error.textContent="";
  }
  function row(item){
    const box=append(list,"fieldset","");
    const title=append(box,"legend","");
    const group=append(box,"div","");
    group.className="breakDays";
    const checks=days.map((day,i)=>{
      const label=append(group,"label","");
      const input=append(label,"input","");
      input.type="checkbox";
      input.checked=item.days.includes(i+1);
      label.append(day);
      return input;
    });
    const times=append(box,"div","");
    times.className="breakTimes";
    function time(label,value){
      const input=append(append(times,"label",label),"input","");
      input.type="time";
      input.required=true;
      input.value=value;
      return input;
    }
    const start=time("Starts",item.start),end=time("Ends",item.end);
    const entry={title,checks,start,end};
    rows.push(entry);
    control(box,"Remove break",()=>{
      dirty=true;
      rows.splice(rows.indexOf(entry),1);
      box.remove();
      update();
      add.focus();
    });
    update();
    return entry;
  }
  saved.forEach(row);
  add.onclick=()=>{
    dirty=true;
    row({days:[1,2,3,4,5],start:"17:00",end:"18:00"}).checks[0].focus();
  };
  control(form,"Discard changes",()=>{
    list.replaceChildren();
    rows.length=0;
    saved.forEach(row);
    update();
    area.open=false;
    area.querySelector("summary").focus();
  });
  form.oninput=()=>error.textContent="";
  form.onsubmit=async event=>{
    event.preventDefault();
    const breaks=[];
    function fail(text,input){
      error.textContent=text;
      input.focus();
    }
    for(const {checks,start,end} of rows){
      const selected=checks.flatMap((check,i)=>check.checked?[i+1]:[]);
      if(!selected.length)return fail("Choose at least one day.",checks[0]);
      if(start.value>=end.value)return fail("End each break later on the same day.",end);
      const other=breaks.findIndex(b=>b.start<end.value && b.end>start.value && b.days.some(d=>selected.includes(d)));
      if(other>=0)return fail("Break "+(breaks.length+1)+" overlaps break "+(other+1)+". Change its days or times.",start);
      breaks.push({days:selected,start:start.value,end:end.value});
    }
    if(await send("rules",{child,revision:s.revision,changes:{breaks}})){
      el("activity").textContent=breaks.length?"Weekly app breaks saved for "+child+".":"Weekly app breaks turned off for "+child+".";
    }else error.textContent="Couldn’t save breaks. Refresh status and review this child’s settings.";
  };
}

function scheduleOptions(card,s,child){
  const rule=s.rules[child].scheduleRequest;
  const area=append(card,"details","");
  append(area,"summary","Schedule requests · "+(rule.enabled?"Up to "+rule.minutes+" min":"Off"));
  const form=append(area,"form","");
  const enabled=checkBox(form,"Let "+child+" ask for a schedule exception",rule.enabled);
  append(form,"p","A parent can lift one weekly break, early start or bedtime pause on one phone. Other restrictions stay in place.");
  const limits=append(form,"div","");
  const inputs={};
  for(const [key,label,max] of [["minutes","Maximum approval",60],["expires","Time to respond",1440],["cooldown","Wait after decline",1440]]){
    const input=append(append(limits,"label",label+" (minutes)"),"input","");
    Object.assign(input,{type:"number",required:true,min:1,max,step:1,value:rule[key]});
    inputs[key]=input;
  }
  enabled.onchange=()=>{
    limits.hidden=!enabled.checked;
    for(const input of Object.values(inputs))input.disabled=!enabled.checked;
  };
  enabled.onchange();
  append(form,"button","Save request settings");
  form.onsubmit=async event=>{
    event.preventDefault();
    const schedule={enabled:enabled.checked};
    if(enabled.checked)for(const [key,input] of Object.entries(inputs))schedule[key]=input.valueAsNumber;
    await send("rules",{child,revision:s.revision,changes:{requests:{schedule}}});
  };
}

function scheduleReview(s,request,item){
  const row=append(el("pending"),"article","");
  const rules=s.rules[item.child];
  let interval;
  if(item.scope==="early")interval="Before opening";
  else if(item.scope==="late")interval="Bedtime from "+formatClock(rules.end);
  else{
    const rule=rules.breaks[Number(item.scope.split(":")[1])];
    interval="Weekly break · "+formatClock(rule.start)+"–"+formatClock(rule.end);
  }
  const phone=item.child+" · Phone "+item.device.slice(-6);
  const until=new Date(item.until*1000).toLocaleTimeString();
  append(row,"h2",phone);
  append(row,"strong",interval+" (phone time)");
  if(item.state==="approved"){
    append(row,"p","Approved for "+item.minutes+" min, ending by "+until+". The phone must sync before the pause ends.");
    return;
  }
  append(row,"p","Reply by "+until+". The timer starts on approval and stops when this pause ends. Other restrictions still apply.");
  const minutes=append(append(row,"label","Minutes to allow (up to "+item.minutes+")"),"input","");
  Object.assign(minutes,{type:"number",min:1,max:item.minutes,step:1,required:true,value:Math.min(15,item.minutes)});
  const decide=(approve,duration)=>send("scheduleDecision",{request,child:item.child,device:item.device,
    revision:item.revision,scope:item.scope,until:item.until,approve,minutes:duration});
  control(row,"Approve exception",()=>{
    if(!minutes.reportValidity())return;
    const duration=minutes.valueAsNumber;
    confirmAction("Allow "+duration+" min for "+item.child+"?",phone+" · "+interval+". Only this pause can be lifted. Parent mode stays locked.",
      "Allow once",()=>decide(true,duration));
  });
  control(row,"Decline exception",()=>decide(false,item.minutes));
}
