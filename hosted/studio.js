"use strict";
const kinds={contacts:"Contacts",messages:"Messages",required:"Required",background:"Required Background",optional:"Optional",calendars:"Calendars",settings:"Settings"};
const controlNames={brightness:"Brightness",volume:"Media volume",theme:"Light or dark mode",timeout:"Screen timeout",wallpaper:"Wallpaper",bluetooth:"Bluetooth headphones",wifi:"Connect to Wi-Fi",ringtone:"Ringtone",alarm:"Alarm clock",flashlight:"Flashlight"};
const appTypes=["background","required","optional"];
const weekdays=["Mon","Tue","Wed","Thu","Fri","Sat","Sun"];
function field(root,title,value="",type="text"){
  const label=append(root,"label",title);
  const input=append(label,"input","");
  input.type=type;input.value=value;return input;
}
function checkBox(root,title,on){
  const input=field(root,title,"","checkbox");
  input.checked=on;input.parentElement.className="check";return input;
}
function selectField(root,title,items,current){
  const label=append(root,"label",title);
  const select=append(label,"select","");
  select.setAttribute("aria-label",title);
  for(const [id,text] of items)select.add(new Option(text,id));
  select.value=current;
  return select;
}
function openBuilder(title,saveTitle,submit){
  const d=el("builder"),form=el("build");
  form.replaceChildren();append(form,"h2",title);
  const content=append(form,"div","");
  const error=append(form,"p","");error.setAttribute("role","alert");
  append(form,"button",saveTitle);
  control(form,"Cancel",()=>d.close());
  form.onsubmit=async e=>{
    e.preventDefault();
    try{
      if(await submit()){d.close();return;}
      error.textContent="Check for duplicate names or priorities. Refresh if another parent made changes.";
    }catch(ex){error.textContent=ex.message;}
  };
  const before=dirty;
  d.onclose=()=>{dirty=before;form.replaceChildren();};
  d.showModal();return content;
}
function periodsOf(s){return Object.entries(s.studio.periods).sort((a,b)=>b[1].priority-a[1].priority);}
function activePeriod(s,rows,now=new Date()){
  const time=now.toTimeString().slice(0,5),day=now.getDay()||7;
  return periodsOf(s).find(([id,p])=>rows[id]&&(p.start<p.end?
    p.days.includes(day)&&p.start<=time&&time<p.end:
    p.days.includes(day)&&time>=p.start||p.days.includes(day===1?7:day-1)&&time<p.end))?.[0]||"everyday";
}
function resolved(s,rows,id){
  const selected={...rows.everyday,...rows[id]},out={};
  for(const [kind,key] of Object.entries(selected))out[kind]=s.studio.policies[kind][key];
  return out;
}
function warnings(root,s,rows,id){
  const chosen=resolved(s,rows,id),first=new Map();
  for(const kind of appTypes)for(const pkg of chosen[kind]?.value||[]){
    if(!first.has(pkg))first.set(pkg,kind);
    else append(root,"p",(s.catalog[pkg]||pkg)+" · "+kinds[first.get(pkg)]+" wins over "+kinds[kind]+". "+(first.get(pkg)==="background"?"Hidden from the launcher.":"Children cannot remove it.")).className="warning";
  }
}
function assignmentCard(card,s,child,edit){
  const rows=s.studio.assignments[child]||{},active=activePeriod(s,rows);
  append(card,"small",(s.studio.periods[active]?.name||"Everyday")+" · Browser time");
  const summary=append(card,"div","");summary.className="summary";
  const current=resolved(s,rows,active);
  for(const [kind,label] of Object.entries(kinds)){
    const row=append(summary,"div","");
    append(row,"span",label);
    append(row,"b",current[kind]?.name||fallback(s,child,kind));
  }
  warnings(card,s,rows,active);
  if(edit)control(card,"Assign policies",()=>assign(s,child,rows));
}
function fallback(s,child,k){
  if(k==="messages")return {approved:"Send and receive",receive:"Receive only",off:"Off"}[s.rules[child].texting];
  if(k==="contacts")return "All approved";
  if(k==="required")return "Core phone tools";
  if(k==="background")return "System essentials";
  if(k==="optional")return "None added yet";
  if(k==="calendars")return "View phone calendar";
  if(k==="settings")return "Standard locked settings";
  return "Default profile rules";
}
function assign(s,child,source){
  const rows=JSON.parse(JSON.stringify(source));rows.everyday??={};
  const root=openBuilder(child+" · Assign policies","Save assignments",()=>send("assign",{child,rows}));
  append(root,"p","Everyday applies 24/7. One scheduled period can replace individual policies. Higher priority wins.");
  const tabs=append(root,"div",""),body=append(root,"div","");
  let selected="everyday";
  function draw(){
    tabs.replaceChildren();body.replaceChildren();
    for(const [id,p] of [["everyday",{name:"Everyday"}],...periodsOf(s)]){
      control(tabs,p.name,()=>{selected=id;draw();});
      tabs.lastChild.className=id===selected?"":"quiet";
    }
    if(selected!=="everyday"){
      const p=s.studio.periods[selected];
      const enabled=checkBox(body,"Use "+p.name+" · "+p.start+" – "+p.end,!!rows[selected]);
      enabled.onchange=()=>{if(enabled.checked)rows[selected]={};else delete rows[selected];draw();};
      if(!enabled.checked)return;
    }
    const preview=append(body,"div","");preview.setAttribute("role","status");
    const phone=append(body,"aside","");phone.className="policyPreview";
    function update(){
      preview.replaceChildren();
      warnings(preview,s,rows,selected);
      const policy=resolved(s,rows,selected);
      phone.replaceChildren();
      append(phone,"small","Phone preview · "+(s.studio.periods[selected]?.name||"Everyday"));
      const background=new Set(policy.background?.value||[]);
      const required=new Set(policy.required?.value||[]);
      function apps(kind,items){
        if(items.length)append(phone,"div",kind+" · "+items.map(pkg=>s.catalog[pkg]||pkg).join(", "));
      }
      append(phone,"div","Contacts · "+(policy.contacts?.name||"All approved"));
      append(phone,"div","Messages · "+(policy.messages?.name||fallback(s,child,"messages")));
      apps("Required",[...required].filter(pkg=>!background.has(pkg)));
      apps("Add apps",(policy.optional?.value||[]).filter(pkg=>!background.has(pkg)&&!required.has(pkg)));
      if(policy.calendars)append(phone,"div","Calendar · "+(Object.keys(policy.calendars.value).join(", ")||"Hidden"));
      if(policy.settings)append(phone,"div","Settings · "+(policy.settings.value.map(k=>controlNames[k]).join(", ")||"Locked"));
      apps("Hidden background apps",[...background]);
    }
    for(const [kind,label] of Object.entries(kinds)){
      const choices=Object.entries(s.studio.policies[kind]).map(([k,v])=>[k,v.name]);
      const base=selected==="everyday"?"Keep · "+fallback(s,child,kind):
        "Everyday · "+(s.studio.policies[kind][rows.everyday[kind]]?.name||fallback(s,child,kind));
      const pick=selectField(body,label,[["",base],...choices],rows[selected][kind]||"");
      pick.onchange=()=>{if(pick.value)rows[selected][kind]=pick.value;else delete rows[selected][kind];update();};
    }
    body.append(phone);
    update();
    if(!periodsOf(s).length)append(body,"p","Create a period in Schedules to add an override.");
    append(body,"p","This preview shows assignments. Actual access also depends on installation, phone support and existing safeguards. Ordinary installs cannot enforce kiosk restrictions.");
  }
  draw();
}
function impacted(s,id,kind){
  return Object.entries(s.studio.assignments).filter(([,rows])=>kind?
    Object.values(rows).some(row=>row[kind]===id):!!rows[id]).map(([child])=>child);
}
function schedule(s,id,p={name:"",priority:Math.max(0,...periodsOf(s).map(([,v])=>v.priority))+1,start:"08:00",end:"15:00",days:[1,2,3,4,5]}){
  const root=openBuilder("Time period","Save period",()=>{
    const item={name:name.value.trim(),start:start.value,end:end.value,priority:Number(rank.value),days:boxes.flatMap((v,i)=>v.checked?[i+1]:[])};
    if(!item.days.length||item.start===item.end)throw Error("Select days and two different times.");
    if(periodsOf(s).some(([k,v])=>k!==id&&v.priority===item.priority))throw Error("Choose a unique priority.");
    return send("period",{id,item});
  });
  const name=field(root,"Period name",p.name);name.required=true;
  const boxes=weekdays.map((v,i)=>checkBox(root,v,p.days.includes(i+1)));
  const start=field(root,"Starts",p.start,"time"),end=field(root,"Ends",p.end,"time"),rank=field(root,"Priority",p.priority,"number");
  rank.min=1;rank.max=999;
  append(root,"p","Higher numbers win. Overnight periods start on the selected days. Uses the phone’s local time.");
  if(id)append(root,"p","Assigned to "+(impacted(s,id).join(", ")||"no children"));
}
function appPicker(root,s,value){
  const set=new Set(value),search=field(root,"Search apps or paste a Play link","","search");
  const chosen=append(root,"div",""),list=append(root,"div","");
  const catalog={...s.catalog};
  for(const kind of appTypes)for(const policy of Object.values(s.studio.policies[kind]))
    for(const pkg of policy.value)catalog[pkg]??=pkg;
  function draw(){
    list.replaceChildren();chosen.replaceChildren();
    const q=search.value.trim();
    let id=q;
    if(q.startsWith("https://")){
      try{
        const url=new URL(q);
        id=url.origin==="https://play.google.com" && url.pathname==="/store/apps/details"?url.searchParams.get("id")||"":"";
      }catch{id="";}
    }
    if(/^[a-zA-Z]\w*(\.[a-zA-Z]\w*)+$/.test(id)&&!id.startsWith("org.kidsphone."))catalog[id]??=id;
    for(const pkg of new Set([...set,...Object.keys(catalog)])){
      const label=catalog[pkg]||pkg;
      if(!set.has(pkg)&&q&&(!id||!(label+" "+pkg).toLowerCase().includes(id.toLowerCase())))continue;
      const row=append(set.has(pkg)?chosen:list,"div","");row.className="listing";
      const info=append(row,"div","");
      append(info,"b",label);append(info,"div",s.catalog[pkg]?pkg:"Private package · Verify before installing");
      control(row,set.has(pkg)?"Remove":"Add",()=>{if(set.has(pkg))set.delete(pkg);else set.add(pkg);draw();});
    }
    if(!list.childElementCount&&q)append(list,"p","No other matches. Paste the full Google Play listing link.");
  }
  search.oninput=draw;draw();
  append(root,"p","Links entered here stay private. Use Add public listing on the Apps page to share a verified listing.");
  return ()=>[...set];
}
function policyEditor(s,kind,id,policy){
  const root=openBuilder(kinds[kind]+" policy","Save policy",()=>send("policy",{kind,id,item:{name:name.value.trim(),value:read()}}));
  const name=field(root,"Policy name",policy?.name||"");name.required=true;name.maxLength=64;
  const value=policy?.value;let read;
  if(id)append(root,"p","Used by "+(impacted(s,id,kind).join(", ")||"no children"));
  if(appTypes.includes(kind))read=appPicker(root,s,value||[]);
  else if(kind==="messages"){
    const mode=selectField(root,"Texting",Object.entries({approved:"Send and receive",receive:"Receive only",off:"Off"}),value||"approved");
    append(root,"p","Contacts determines who can exchange messages.");read=()=>mode.value;
  }else if(kind==="calendars"){
    const entries=[];
    function add(key="",[mode,notify]=["read",false]){
      const row=append(root,"article","");
      const title=field(row,"Synced calendar name",key);
      const pick=selectField(row,"Access",[["read","Read only"],["write","Read/write"],["hidden","Hidden"]],mode);
      const reminders=checkBox(row,"Show a reminder on the launcher 15 minutes before timed events",notify);
      pick.onchange=()=>{reminders.disabled=pick.value==="hidden";};
      entries.push({title,pick,reminders});
    }
    append(root,"p","Use distinct synced calendar names. Read/write allows adding events and editing single timed events without guests in the next 30 days after parent setup. Reminders show the time on the Kids Phone home screen. They do not trigger system notifications.");
    for(const [k,v] of Object.entries(value||{}))add(k,v);
    control(root,"Add calendar",()=>add());
    read=()=>{
      const out=Object.create(null);
      for(const {title,pick,reminders} of entries){
        if(pick.value==="hidden")continue;
        const key=title.value.trim();if(!key||out[key])throw Error("Enter distinct calendar names.");
        out[key]=[pick.value,reminders.checked];
      }
      return out;
    };
  }else{
    if(kind==="settings")append(root,"p","The preview supports launcher brightness, media volume, theme, wallpaper and flashlight. Screen timeout requires a managed phone. One-time alarms and built-in ringtones require parent setup. Managed phones can select saved personal Wi-Fi networks. Enabling Bluetooth turns on the radio for all paired devices, including headphones. Parents pair new devices.");
    const items=kind==="settings"?controlNames:{all:"All approved",family:"Family contacts",parents:"Parent accounts",...Object.fromEntries(s.groups.filter(g=>!["all","family","parents"].includes(g)).map(g=>[g,"Group · "+g]))};
    const boxes=Object.entries(items).map(([key,label])=>[key,checkBox(root,label,value?.includes(key))]);
    if(kind==="contacts")append(root,"p","Any selected group grants access. No selections means nobody.");
    read=()=>boxes.filter(([,input])=>input.checked).map(([k])=>k);
  }
}
function renderStudio(s){
  const edit=s.available&&s.role!=="viewer";
  const schedules=el("lib-schedules");schedules.replaceChildren();
  const schedCard=append(schedules,"article","");
  schedCard.className="panelCard studioToolbar";
  append(schedCard,"p","Create once. Assign to a child in Family. Only the highest priority matching period applies.").className="muted";
  if(edit){
    const schedBtns=append(schedCard,"div","");
    schedBtns.className="btnRow";
    control(schedBtns,"New period",()=>schedule(s));
    for(const [name,start,end,priority,days] of [["School","08:00","15:00",10,[1,2,3,4,5]],["Sleep","20:00","07:00",20,[1,2,3,4,5,6,7]]]){
      if(!periodsOf(s).some(([,p])=>p.name===name))control(schedBtns,"Use "+name,()=>schedule(s,undefined,{name,start,end,priority,days}),"quiet");
    }
  }
  for(const [id,p] of periodsOf(s)){
    const card=append(schedules,"article","");
    card.className="panelCard periodCard";
    append(card,"h2",p.name+" · Priority "+p.priority);
    append(card,"p",p.days.map(i=>weekdays[i-1]).join(" ")+" · "+p.start+" – "+p.end).className="muted";
    append(card,"p","Used by "+(impacted(s,id).join(", ")||"no children")).className="mutedSmall";
    if(edit){
      const btns=append(card,"div","");
      btns.className="btnRow";
      control(btns,"Edit period",()=>schedule(s,id,p),"quiet smallBtn");
      control(btns,"Remove period",()=>confirmAction("Remove "+p.name+"?","This removes its overrides for every child.","Remove",()=>send("period",{id,remove:true})),"danger smallBtn");
    }
  }
  const apps=el("lib-apps");apps.replaceChildren();
  const appsIntro=append(apps,"article","");
  appsIntro.className="panelCard studioToolbar";
  append(appsIntro,"p","One list of each type can apply. Background apps take priority over required apps, then optional apps. Background service health and location permissions still need parent verification.").className="muted";
  if(edit){
    const appBtns=append(appsIntro,"div","");
    appBtns.className="btnRow";
    control(appBtns,"Add public listing",()=>{
      const root=openBuilder("Add public listing","Verify and share",async()=>{
        let url;
        try{url=new URL(link.value.trim());}catch{throw Error("Paste the app’s Google Play link.");}
        if(url.origin!=="https://play.google.com"||url.pathname!=="/store/apps/details"||!url.searchParams.get("id"))
          throw Error("Use a Google Play app listing.");
        const ok=await send("listing",{package:url.searchParams.get("id")});
        if(!ok)throw Error("Could not verify this public listing. Try again later or add it privately in a policy.");
        return true;
      });
      const link=field(root,"Google Play link","","url");link.required=true;
      append(root,"p","Only the package ID goes to Play for verification. All families can find the public title and package. This does not grant access.");
    });
  }
  const search=field(appsIntro,"Search shared catalog","","search");
  search.parentElement.className="studioSearchField";
  const results=append(appsIntro,"div","");
  results.className="studioResults";
  search.oninput=()=>{
    results.replaceChildren();
    const q=search.value.trim().toLowerCase();
    if(!q)return;
    for(const [pkg,title] of Object.entries(s.catalog).filter(pair=>pair.join(" ").toLowerCase().includes(q)).slice(0,20)){
      const card=append(results,"article","");append(card,"h2",title);append(card,"p",pkg).className="mutedSmall";
      if(edit)control(card,"Add to policy",()=>{
        const root=openBuilder("Add "+title,"Save to policy",()=>{
          const [kind,id]=choice.value.split("/");
          const p=s.studio.policies[kind][id];
          return send("policy",{kind,id,item:{name:p.name,value:[...new Set([...p.value,pkg])]}});
        });
        const choice=selectField(root,"App policy",["required","background","optional"].flatMap(kind=>
          Object.entries(s.studio.policies[kind]).map(([id,p])=>[kind+"/"+id,kinds[kind]+" · "+p.name])),"required/0");
        const note=append(root,"p","");
        choice.onchange=()=>{const [kind,id]=choice.value.split("/");note.textContent="Used by "+(impacted(s,id,kind).join(", ")||"no children");};
        choice.onchange();
      },"smallBtn");
    }
    if(!results.childElementCount)append(results,"p","No matching apps. Add a public listing or paste a private link in a policy.").className="muted";
  };
  const sectionDescriptions={
    calendars:"Control which synced calendars appear on your child’s phone and whether event reminders are shown.",
    messages:"Choose whether your child can send and receive texts, receive only, or turn texting off.",
    settings:"Select which device controls your child can adjust on the phone."
  };
  for(const [kind,label] of Object.entries(kinds)){
    let root;
    if(appTypes.includes(kind)){
      root=append(apps,"article","");
      root.className="panelCard studioSectionCard";
      const head=append(root,"div","");
      head.className="panelSubhead";
      append(head,"h2",label);
      if(edit){
        const btns=append(head,"div","");
        btns.className="btnRow";
        control(btns,"New "+label+" policy",()=>policyEditor(s,kind),"quiet smallBtn");
      }
    }else if(kind==="contacts"){
      root=el("lib-"+kind);
      root.replaceChildren();
    }else{
      const host=el("lib-"+kind);
      host.replaceChildren();
      root=append(host,"article","");
      root.className="panelCard studioSectionCard";
      const head=append(root,"div","");
      head.className="panelSubhead";
      append(head,"h2",label+" policies");
      if(edit){
        const btns=append(head,"div","");
        btns.className="btnRow";
        control(btns,"New "+label+" policy",()=>policyEditor(s,kind),"smallBtn");
      }
      if(sectionDescriptions[kind])append(root,"p",sectionDescriptions[kind]).className="muted";
    }
    if(kind==="contacts" && edit){
      const btns=append(root,"div","");
      btns.className="btnRow";
      control(btns,"New "+label+" policy",()=>policyEditor(s,kind),"smallBtn");
    }
    for(const [id,p] of Object.entries(s.studio.policies[kind])){
      const row=append(root,"div","");row.className="listing";
      const info=append(row,"div","");append(info,"b",p.name);
      const users=impacted(s,id,kind);
      const description=appTypes.includes(kind)?p.value.map(pkg=>s.catalog[pkg]||pkg).join(", ")||"Empty list":"";
      append(info,"div",[description,users.length?"Used by "+users.join(", "):"Unassigned"].filter(Boolean).join(" · "));
      if(edit)control(row,"Edit",()=>policyEditor(s,kind,id,p));
    }
  }
  const contacts=el("lib-contacts");
  append(contacts,"h2","Contact groups");
  append(contacts,"p","Group names are shared. Choose members separately for each child. A contact can belong to more than one group.").className="muted";
  const names=append(contacts,"div","");names.className="groupNames";
  for(const name of s.groups)append(names,"span",name);
  if(edit && s.groups.length<32){
    const groupBtns=append(contacts,"div","");
    groupBtns.className="btnRow";
    control(groupBtns,"New group",()=>{
      const root=openBuilder("New contact group","Create group",()=>{
        const value=name.value.trim();
        if(!value || [...s.groups,"All","Family"].some(g=>g.toLowerCase()===value.toLowerCase()))
          throw Error("Choose a unique group name. All and Family are reserved.");
        return send("addGroup",{name:value});
      });
      const name=field(root,"Group name");name.required=true;name.maxLength=32;
      append(root,"p","Start with an empty group. Add members below, then select the group in a Contacts policy.");
      name.focus();
    },"quiet smallBtn");
  }
  if(edit)for(const child of Object.keys(s.children)){
    const group=append(contacts,"details","");append(group,"summary","Groups for "+child);
    for(const c of s.contacts.filter(c=>!c.child||c.child===child)){
      const member=append(group,"div","");member.className="listing";
      const info=append(member,"div","");
      append(info,"b",c.name);
      append(info,"div",c.number);
      const selected=Object.hasOwn(c.memberships,child)?c.memberships[child]:[];
      append(info,"div",selected.join(", ")||"No groups");
      control(member,"Edit groups",()=>{
        const root=openBuilder(c.name+" · "+child,"Save groups",()=>send("groups",{child,id:c.id,groups:boxes.filter(([,b])=>b.checked).map(([g])=>g)}));
        append(root,"p",c.number+" · Changes apply only to "+child+".");
        const boxes=s.groups.map(g=>[g,checkBox(root,g,selected.includes(g))]);
      });
    }
  }
}
