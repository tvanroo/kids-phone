"use strict";
const el = id => document.getElementById(id);
const urlParams = new URLSearchParams(location.search);
const isChildParentEmbedded = urlParams.get("client") === "child_parent";
const isEmbeddedApp = isChildParentEmbedded || urlParams.get("client") === "android_parent";
const embeddedDeviceId = urlParams.get("device") || "";
if(isEmbeddedApp && document.body) document.body.classList.add("embeddedApp");
if("serviceWorker" in navigator && location.protocol==="https:"){
  navigator.serviceWorker.register("/sw.js").catch(()=>{});
}
const isIosSafari=/iPhone|iPad|iPod/.test(navigator.userAgent) && !window.navigator.standalone && !isEmbeddedApp;
let wizardOpen=false;
let wizardStep=1;
let wizardMode="child";
let wizardChild="";
let wizardProfile="Older Kids";
function updateIosBanner(){
  const b=el("iosInstallBanner");
  if(!b)return;
  b.hidden=!(isIosSafari && !localStorage.getItem("fpIosBannerDismissed"));
}
if(el("dismissIosBanner")) el("dismissIosBanner").onclick=()=>{
  localStorage.setItem("fpIosBannerDismissed","1");
  updateIosBanner();
};
if(el("openWizard")) el("openWizard").onclick=()=>{
  wizardOpen=!wizardOpen;
  wizardStep=1;
  if(state) renderGuidedWizard(state);
};
function renderGuidedWizard(s){
  const host=el("guidedWizard");
  if(!host)return;
  host.hidden=!wizardOpen || !s || !s.available || s.role==="viewer";
  if(host.hidden)return;
  host.replaceChildren();
  const progress=append(host,"div","");
  progress.className="wizardProgress";
  for(let i=1;i<=4;i++){
    const seg=append(progress,"div","");
    seg.className="wizardStepSeg"+(i<wizardStep?" isDone":i===wizardStep?" isActive":"");
  }
  const head=append(host,"div","");
  head.className="panelSubhead";
  append(head,"span","STEP "+wizardStep+" OF 4 · ~2 MIN SETUP").className="eyebrow";
  control(head,"Close",()=>{wizardOpen=false;host.hidden=true;},"quiet smallBtn");

  if(wizardStep===1){
    append(host,"h2","How are we setting up?");
    append(host,"p","Pick your goal. Every step saves automatically as you go.").className="muted";
    const grid=append(host,"div","");
    grid.className="wizardChoiceGrid";
    const c1=append(grid,"button","");
    c1.type="button";
    c1.className="wizardChoiceCard"+(wizardMode==="child"?" isSelected":"");
    append(c1,"strong","Set up a kid’s phone");
    append(c1,"span","Pair a separate Android phone for your child with starter safe apps.");
    c1.onclick=()=>{wizardMode="child";renderGuidedWizard(s);};
    const c2=append(grid,"button","");
    c2.type="button";
    c2.className="wizardChoiceCard"+(wizardMode==="test"?" isSelected":"");
    append(c2,"strong","Test Kids Mode on THIS phone");
    append(c2,"span","Try the locked home screen right now before handing a phone over.");
    c2.onclick=()=>{wizardMode="test";renderGuidedWizard(s);};
    const actions=append(host,"div","");
    actions.className="btnRow";
    control(actions,"Continue →",()=>{wizardStep=2;renderGuidedWizard(s);});
  }else if(wizardStep===2){
    append(host,"h2",wizardMode==="test"?"Who are we previewing?":"Who is this phone for?");
    append(host,"p","Starter safe apps (Phone, Messages, Clock, Calculator, Camera, Gallery) are turned on automatically.").className="muted";
    const lbl=append(host,"label","Child’s first name");
    const inp=append(lbl,"input","");
    inp.placeholder="Olive";
    inp.value=wizardChild;
    inp.oninput=()=>{wizardChild=inp.value;};
    const grid=append(host,"div","");
    grid.className="wizardChoiceGrid";
    for(const [name,age,desc] of [
      ["Young Kids","Ages 6–9","Bedtime 7:30 PM · Safe apps only"],
      ["Older Kids","Ages 10–12","Bedtime 8:30 PM · Approved apps + requests"],
      ["Teens","Ages 13–17","Bedtime 10:00 PM · Flexible routines"]
    ]){
      const card=append(grid,"button","");
      card.type="button";
      card.className="wizardChoiceCard"+(wizardProfile===name?" isSelected":"");
      append(card,"strong",name+" · "+age);
      append(card,"span",desc);
      card.onclick=()=>{wizardProfile=name;renderGuidedWizard(s);};
    }
    const actions=append(host,"div","");
    actions.className="btnRow";
    control(actions,"← Back",()=>{wizardStep=1;renderGuidedWizard(s);},"quiet");
    control(actions,"Save & Continue →",async()=>{
      const chosen=(wizardChild||inp.value).trim();
      if(!chosen){inp.focus();return;}
      wizardChild=chosen;
      if(!s.children[chosen]){
        const ok=await send("child",{name:chosen,profile:wizardProfile});
        if(!ok)return;
      }
      wizardStep=3;
      if(state) renderGuidedWizard(state);
    });
  }else if(wizardStep===3){
    append(host,"h2","Connect "+(wizardChild||"the child’s")+" phone");
    if(wizardMode==="test"){
      append(host,"p","Open Family Phone on the Android phone you’re testing, unlock Parent Mode, and tap Sign in to pair this phone (no QR needed).").className="muted";
    }else{
      append(host,"p","Scan the pairing QR from Family Phone on the child’s phone, or tap Sign in to pair this phone (no QR needed).").className="muted";
    }
    if(activePair && activePair.child===wizardChild){
      const img=append(host,"img","");
      img.src=activePair.qr;
      img.alt="Pairing QR for "+wizardChild;
      img.className="wizardQrImg";
    }
    const actions=append(host,"div","");
    actions.className="btnRow";
    control(actions,"← Back",()=>{wizardStep=2;renderGuidedWizard(s);},"quiet");
    if(wizardChild && s.children[wizardChild]){
      control(actions,"Show pairing QR",async()=>{
        await send("pair",{child:wizardChild});
        if(state) renderGuidedWizard(state);
      });
    }
    control(actions,"Copy setup link",()=>{
      navigator.clipboard?.writeText(location.origin+"/setup");
      el("activity").textContent="Copied https://familyphone.app/setup";
    },"quiet");
    control(actions,"I’m paired · Next →",()=>{wizardStep=4;renderGuidedWizard(s);},"quiet");
  }else{
    append(host,"h2","✓ Ready for handoff!");
    append(host,"p",(wizardChild||"Your child")+"’s starter profile is live with safe baseline apps, bedtime schedule, and Cloudflare Families DNS filtering.").className="muted";
    const pills=append(host,"div","");
    pills.className="btnRow";
    for(const lbl of ["Safe Apps On","DNS Filtered","In-App Requests Ready"]){
      const p=append(pills,"span",lbl);
      p.className="pill ok";
    }
    const actions=append(host,"div","");
    actions.className="btnRow mtMd";
    control(actions,"Done · Open Family",()=>{wizardOpen=false;renderGuidedWizard(s);});
    const smsLink=append(actions,"a","Text web portal link");
    const smsPhone=s.accountPhone||"";
    smsLink.href="sms:"+smsPhone+"?body="+encodeURIComponent("Family Phone web console: "+location.origin+"/");
    smsLink.className="pill mutedPill navPill";
    const link=append(actions,"a","Enable Durable Kiosk (/setup)");
    link.href="/setup";
    link.className="pill mutedPill navPill";
  }
}
const phone=phoneTools();
const regions=new Intl.DisplayNames(["en"],{type:"region"});
const regionLabel=code=>regions.of(code)+" (+"+phone.getCountryCallingCode(code)+")";
const priorityCountries=["US","CA","GB","AU","NZ","IE","DE","FR","NL","ES","IT","JP","MX"];
const countries=phone.getCountries().sort((a,b)=>{
  const ai=priorityCountries.indexOf(a), bi=priorityCountries.indexOf(b);
  if(ai>=0 && bi>=0)return ai-bi;
  if(ai>=0)return -1;
  if(bi>=0)return 1;
  return regionLabel(a).localeCompare(regionLabel(b));
});
const displayNumber=raw=>{
  if(!raw)return "";
  const parsed=phone.parsePhoneNumberFromString(raw);
  if(!parsed)return raw;
  return homeCountry && parsed.country===homeCountry ? parsed.formatNational() : parsed.formatInternational();
};
const STREET_SUFFIXES={
  street:"St",avenue:"Ave",road:"Rd",drive:"Dr",
  boulevard:"Blvd",lane:"Ln",court:"Ct",place:"Pl",parkway:"Pkwy"
};
const DIRECTIONALS={
  north:"N",south:"S",east:"E",west:"W",
  northeast:"NE",northwest:"NW",southeast:"SE",southwest:"SW"
};
const US_STATES={
  alabama:"AL",alaska:"AK",arizona:"AZ",arkansas:"AR",california:"CA",colorado:"CO",
  connecticut:"CT",delaware:"DE","district of columbia":"DC",florida:"FL",georgia:"GA",
  hawaii:"HI",idaho:"ID",illinois:"IL",indiana:"IN",iowa:"IA",kansas:"KS",kentucky:"KY",
  louisiana:"LA",maine:"ME",maryland:"MD",massachusetts:"MA",michigan:"MI",minnesota:"MN",
  mississippi:"MS",missouri:"MO",montana:"MT",nebraska:"NE",nevada:"NV","new hampshire":"NH",
  "new jersey":"NJ","new mexico":"NM","new york":"NY","north carolina":"NC","north dakota":"ND",
  ohio:"OH",oklahoma:"OK",oregon:"OR",pennsylvania:"PA","rhode island":"RI","south carolina":"SC",
  "south dakota":"SD",tennessee:"TN",texas:"TX",utah:"UT",vermont:"VT",virginia:"VA",
  washington:"WA","west virginia":"WV",wisconsin:"WI",wyoming:"WY"
};
const SUFFIX_RE=/\b(street|avenue|road|drive|boulevard|lane|court|place|parkway)\b\.?/gi;
const UNIT_RE=/\b(apartment|suite)\b\.?/gi;
const POST_NUM_DIR_RE=/^(\s*\d+[A-Za-z]?(?:-\d+)?\s+)(north|south|east|west|northeast|northwest|southeast|southwest)\b\.?/i;
const POST_SUFFIX_DIR_RE=/(\b(?:St|Ave|Rd|Dr|Blvd|Ln|Ct|Pl|Pkwy|Way|Ter|Cir)\.?\s+)(north|south|east|west|northeast|northwest|southeast|southwest)\b\.?(?=\s|$)/i;
const STATE_NAME_ZIP_RE=new RegExp("(,\\s*|\\s+)("+Object.keys(US_STATES).sort((a,b)=>b.length-a.length).join("|")+")(\\s+\\d{5}(?:-\\d{4})?)$","i");
const STATE_CODE_ZIP_RE=/(,\s*|\s+)([a-z]{2})(\s+\d{5}(?:-\d{4})?)$/i;
const CA_POSTAL_RE=/\b([A-Za-z]\d[A-Za-z])[\s-]?(\d[A-Za-z]\d)\b/g;

function normalizeAddress(raw){
  const text=(raw||"").trim().replace(/\s+/g," ");
  if(!text)return "";
  const parts=text.split(",").map(p=>p.trim());
  let street=parts[0].replace(SUFFIX_RE,(_,w)=>STREET_SUFFIXES[w.toLowerCase()]);
  street=street.replace(POST_NUM_DIR_RE,(_,lead,dir)=>lead+DIRECTIONALS[dir.toLowerCase()]);
  street=street.replace(POST_SUFFIX_DIR_RE,(_,lead,dir)=>lead+DIRECTIONALS[dir.toLowerCase()]);
  parts[0]=street;
  let out=parts.join(", ");
  out=out.replace(UNIT_RE,(_,w)=>w.toLowerCase()==="apartment"?"Apt":"Ste");
  out=out.replace(STATE_NAME_ZIP_RE,(_,sep,st,zip)=>sep+US_STATES[st.toLowerCase()]+zip);
  out=out.replace(STATE_CODE_ZIP_RE,(_,sep,st,zip)=>sep+st.toUpperCase()+zip);
  out=out.replace(CA_POSTAL_RE,(_,a,b)=>(a+" "+b).toUpperCase());
  return out;
}

const REGION_COMPLETIONS_BY_TZ={
  "America/Los_Angeles":["Seattle, WA","Bellevue, WA","Portland, OR","San Francisco, CA","Los Angeles, CA"],
  "America/Denver":["Denver, CO","Salt Lake City, UT","Boulder, CO","Albuquerque, NM","Boise, ID"],
  "America/Phoenix":["Phoenix, AZ","Tucson, AZ","Scottsdale, AZ","Mesa, AZ"],
  "America/Chicago":["Chicago, IL","Austin, TX","Dallas, TX","Minneapolis, MN","Houston, TX"],
  "America/New_York":["New York, NY","Boston, MA","Atlanta, GA","Philadelphia, PA","Washington, DC"],
  "America/Anchorage":["Anchorage, AK","Fairbanks, AK","Juneau, AK"],
  "Pacific/Honolulu":["Honolulu, HI","Kailua, HI","Hilo, HI"],
  "America/Toronto":["Toronto, ON","Ottawa, ON","Montreal, QC","Mississauga, ON","Hamilton, ON"],
  "America/Vancouver":["Vancouver, BC","Victoria, BC","Surrey, BC","Burnaby, BC"],
  "Europe/London":["London, SW1A 1AA","Manchester","Birmingham","Bristol","Edinburgh"],
  "Europe/Dublin":["Dublin","Cork","Galway"],
  "Europe/Paris":["Paris","Lyon","Marseille","Toulouse"],
  "Europe/Berlin":["Berlin","Munich","Hamburg","Frankfurt"]
};
const REGION_COMPLETIONS_BY_COUNTRY={
  US:["Seattle, WA","Denver, CO","Chicago, IL","New York, NY","Austin, TX"],
  CA:["Toronto, ON","Vancouver, BC","Montreal, QC","Calgary, AB","Ottawa, ON"],
  GB:["London, SW1A 1AA","Manchester","Birmingham","Bristol","Edinburgh"],
  AU:["Sydney NSW","Melbourne VIC","Brisbane QLD","Perth WA"]
};
function regionalAddressCities(){
  const tz=state?.timezone || browserZone;
  if(REGION_COMPLETIONS_BY_TZ[tz])return REGION_COMPLETIONS_BY_TZ[tz];
  if(homeCountry && REGION_COMPLETIONS_BY_COUNTRY[homeCountry])return REGION_COMPLETIONS_BY_COUNTRY[homeCountry];
  return REGION_COMPLETIONS_BY_COUNTRY.US;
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

// Human-friendly time zones with searchable city/abbreviation aliases
const tzAliases={
  "America/Los_Angeles":"seattle san francisco portland san diego las vegas vancouver pst pdt pacific west coast",
  "America/Denver":"salt lake city boulder albuquerque mst mdt mountain",
  "America/Phoenix":"arizona tucson scottsdale mst",
  "America/Chicago":"dallas austin houston minneapolis st louis nashville new orleans cst cdt central",
  "America/New_York":"boston miami atlanta philadelphia washington dc detroit toronto est edt eastern east coast",
  "America/Anchorage":"alaska akst akdt",
  "Pacific/Honolulu":"hawaii hst",
  "Europe/London":"uk united kingdom england britain gmt bst",
  "Europe/Dublin":"ireland",
  "Europe/Paris":"france cet cest",
  "Europe/Berlin":"germany munich frankfurt cet cest",
  "Europe/Amsterdam":"netherlands holland cet cest",
  "Asia/Tokyo":"japan jst",
  "Australia/Sydney":"melbourne aedt aest"
};
function rawTimezones(){
  try{ return Intl.supportedValuesOf("timeZone"); }
  catch{ return ["America/Los_Angeles","America/Denver","America/Phoenix","America/Chicago","America/New_York","America/Anchorage","Pacific/Honolulu","Europe/London","Europe/Paris","Europe/Berlin","Asia/Tokyo","Australia/Sydney","UTC"]; }
}
const tzLabelCache=new Map();
function buildTimezoneEntry(tz){
  if(tzLabelCache.has(tz))return tzLabelCache.get(tz);
  const now=new Date();
  let zoneName="", shortName="", offset="";
  try{
    const parts=new Intl.DateTimeFormat("en-US",{timeZone:tz,timeZoneName:"longGeneric"}).formatToParts(now);
    zoneName=parts.find(p=>p.type==="timeZoneName")?.value || "";
  }catch{
    try{
      const parts=new Intl.DateTimeFormat("en-US",{timeZone:tz,timeZoneName:"long"}).formatToParts(now);
      zoneName=parts.find(p=>p.type==="timeZoneName")?.value || "";
    }catch{}
  }
  try{
    const parts=new Intl.DateTimeFormat("en-US",{timeZone:tz,timeZoneName:"short"}).formatToParts(now);
    shortName=parts.find(p=>p.type==="timeZoneName")?.value || "";
  }catch{}
  try{
    const parts=new Intl.DateTimeFormat("en-US",{timeZone:tz,timeZoneName:"shortOffset"}).formatToParts(now);
    const rawOff=parts.find(p=>p.type==="timeZoneName")?.value || "";
    offset=rawOff==="GMT"?"UTC+0":rawOff.replace(/^GMT/,"UTC");
  }catch{}
  const city=tz.includes("/")?tz.split("/").pop().replace(/_/g," "):tz;
  const label=zoneName && !zoneName.startsWith("GMT")
    ? (zoneName.includes(city)?zoneName:zoneName+" · "+city)+(offset?" ("+offset+")":"")
    : city+(offset?" ("+offset+")":"");
  const entry={
    value:tz,
    label,
    meta:offset || shortName,
    keywords:[tz,city,zoneName,shortName,offset,tzAliases[tz]||""].join(" ").toLowerCase()
  };
  tzLabelCache.set(tz,entry);
  return entry;
}
const priorityZones=["America/Los_Angeles","America/Denver","America/Phoenix","America/Chicago","America/New_York","America/Anchorage","Pacific/Honolulu","Europe/London","Europe/Paris","Europe/Berlin","Asia/Tokyo","Australia/Sydney","UTC"];
const timezoneOptions=rawTimezones().map(buildTimezoneEntry).sort((a,b)=>{
  const ai=priorityZones.indexOf(a.value), bi=priorityZones.indexOf(b.value);
  if(ai>=0 && bi>=0)return ai-bi;
  if(ai>=0)return -1;
  if(bi>=0)return 1;
  return a.label.localeCompare(b.label);
});
function formatTimezoneLabel(tz){
  if(!tz)return "";
  return buildTimezoneEntry(tz).label;
}
const browserZone=Intl.DateTimeFormat().resolvedOptions().timeZone || "America/Los_Angeles";

// Reusable accessible searchable combobox (select mode or free-entry autocomplete mode)
function createCombobox({container,hiddenInput,inputId,placeholder,options=[],freeEntry=false,showSearchIcon=true,onChange}){
  container.classList.add("combo");
  const controlWrap=document.createElement("div");
  controlWrap.className="comboControl";
  if(showSearchIcon){
    controlWrap.insertAdjacentHTML("beforeend",
      '<svg class="comboSearchIcon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><circle cx="11" cy="11" r="8"/><path d="m21 21-4.3-4.3"/></svg>');
  }
  const input=document.createElement("input");
  input.type="text";
  if(inputId)input.id=inputId;
  input.className="comboInput"+(showSearchIcon?"":" noSearchIcon");
  input.placeholder=placeholder || "";
  input.autocomplete="off";
  input.setAttribute("role","combobox");
  input.setAttribute("aria-autocomplete","list");
  input.setAttribute("aria-expanded","false");
  const menuId=(inputId || "combo_"+Math.random().toString(36).slice(2,8))+"_list";
  input.setAttribute("aria-controls",menuId);

  const toggle=document.createElement("button");
  toggle.type="button";
  toggle.className="comboToggle";
  toggle.tabIndex=-1;
  toggle.setAttribute("aria-label","Toggle options");
  toggle.innerHTML='<svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="m6 9 6 6 6-6"/></svg>';

  const menu=document.createElement("div");
  menu.id=menuId;
  menu.className="comboMenu";
  menu.setAttribute("role","listbox");
  menu.hidden=true;

  controlWrap.append(input,toggle);
  container.replaceChildren(controlWrap,menu);

  let items=options;
  let filtered=items;
  let activeIndex=-1;
  let selectedValue=hiddenInput?hiddenInput.value:"";
  let open=false;

  const findOption=val=>items.find(o=>o.value===val);
  function syncInputToSelection(){
    if(freeEntry)return;
    const match=findOption(selectedValue);
    input.value=match?match.label:(selectedValue||"");
  }
  function filterItems(query){
    const q=(query||"").trim().toLowerCase();
    if(!q)return items.slice(0,80);
    const terms=q.split(/\s+/).filter(Boolean);
    return items.filter(o=>{
      const hay=o.keywords || (o.label+" "+o.value).toLowerCase();
      return terms.every(t=>hay.includes(t));
    }).slice(0,80);
  }
  function renderMenu(query){
    filtered=filterItems(query);
    if(freeEntry && !filtered.length){closeMenu();return;}
    menu.replaceChildren();
    if(!filtered.length){
      const empty=document.createElement("div");
      empty.className="comboEmpty";
      empty.textContent="No matching options";
      menu.append(empty);
      activeIndex=-1;
      return;
    }
    filtered.forEach((opt,idx)=>{
      const row=document.createElement("div");
      row.className="comboOption"+(opt.value===selectedValue?" isSelected":"")+(idx===activeIndex?" isActive":"");
      row.setAttribute("role","option");
      row.setAttribute("aria-selected",String(opt.value===selectedValue));
      const main=document.createElement("span");
      main.className="comboOptionMain";
      main.textContent=opt.label;
      row.append(main);
      if(opt.meta){
        const meta=document.createElement("span");
        meta.className="comboOptionMeta";
        meta.textContent=opt.meta;
        row.append(meta);
      }
      if(opt.value===selectedValue){
        const ck=document.createElement("span");
        ck.className="comboCheck";
        ck.textContent="✓";
        row.append(ck);
      }
      row.onmousedown=e=>{e.preventDefault();choose(opt);};
      menu.append(row);
    });
  }
  function openMenu(showAll=false){
    open=true;
    activeIndex=0;
    renderMenu(showAll?"":input.value);
    if(freeEntry && !filtered.length){open=false;return;}
    menu.hidden=false;
    input.setAttribute("aria-expanded","true");
  }
  function closeMenu(){
    open=false;
    menu.hidden=true;
    input.setAttribute("aria-expanded","false");
    activeIndex=-1;
  }
  function choose(opt){
    selectedValue=opt.value;
    if(hiddenInput)hiddenInput.value=opt.value;
    input.value=opt.label;
    closeMenu();
    if(onChange)onChange(opt.value,opt);
  }
  input.onfocus=()=>{
    if(!freeEntry)input.select();
    openMenu(!freeEntry);
  };
  input.oninput=()=>{
    if(freeEntry && hiddenInput)hiddenInput.value=input.value;
    activeIndex=0;
    open=true;
    renderMenu(input.value);
    menu.hidden=freeEntry && !filtered.length;
    input.setAttribute("aria-expanded",String(!menu.hidden));
  };
  input.onkeydown=e=>{
    if(e.key==="ArrowDown"){
      e.preventDefault();
      if(!open)openMenu(!freeEntry);
      else if(filtered.length){
        activeIndex=(activeIndex+1)%filtered.length;
        renderMenu(input.value);
        menu.children[activeIndex]?.scrollIntoView({block:"nearest"});
      }
    }else if(e.key==="ArrowUp"){
      e.preventDefault();
      if(open && filtered.length){
        activeIndex=(activeIndex-1+filtered.length)%filtered.length;
        renderMenu(input.value);
        menu.children[activeIndex]?.scrollIntoView({block:"nearest"});
      }
    }else if(e.key==="Enter" && open && filtered.length){
      e.preventDefault();
      choose(filtered[Math.max(0,activeIndex)]);
    }else if(e.key==="Escape"){
      if(open){e.preventDefault();closeMenu();syncInputToSelection();}
    }
  };
  input.onblur=()=>{
    setTimeout(()=>{
      if(!container.contains(document.activeElement)){
        if(!freeEntry){
          const exact=items.find(o=>o.label.toLowerCase()===input.value.trim().toLowerCase() || o.value.toLowerCase()===input.value.trim().toLowerCase());
          if(exact)choose(exact);
          else syncInputToSelection();
        }
        closeMenu();
      }
    },120);
  };
  toggle.onmousedown=e=>{
    e.preventDefault();
    if(open)closeMenu();
    else{input.focus();openMenu(true);}
  };

  return {
    input,
    setOptions(next){items=next;syncInputToSelection();},
    setValue(val){
      selectedValue=val || "";
      if(hiddenInput)hiddenInput.value=selectedValue;
      syncInputToSelection();
    },
    getValue(){return selectedValue;}
  };
}

// Enhance existing address <input name="address"> with a styled free-entry picklist & live normalization hint
let addressOptions=[];
const addressPickers=[];
function enhanceAddressInput(input){
  if(!input || input.dataset.addressEnhanced)return;
  input.dataset.addressEnhanced="1";
  const wrap=document.createElement("div");
  wrap.className="combo";
  const menu=document.createElement("div");
  menu.className="comboMenu";
  menu.setAttribute("role","listbox");
  menu.hidden=true;
  const hint=document.createElement("span");
  hint.className="fieldHint addressHint";
  hint.setAttribute("aria-live","polite");
  input.parentNode.insertBefore(wrap,input);
  wrap.append(input,menu);
  wrap.parentNode.insertBefore(hint,wrap.nextSibling);
  let active=-1, matches=[];
  const updateHint=()=>{
    const raw=input.value.trim();
    const norm=normalizeAddress(raw);
    hint.textContent=(raw && norm && norm!==raw)?"Will save as "+norm:"";
  };
  const buildMatches=()=>{
    const raw=input.value.trim();
    const q=raw.toLowerCase();
    const norm=normalizeAddress(raw);
    const out=[];
    const seen=new Set();
    const push=(value,tag,label=value)=>{
      const key=value.toLowerCase();
      if(!value || seen.has(key))return;
      seen.add(key);
      out.push({value,label,tag});
    };
    if(raw && norm && norm!==raw)push(norm,"Normalized");
    for(const addr of addressOptions){
      if(!q || addr.toLowerCase().includes(q))push(addr,"Household");
    }
    const cities=regionalAddressCities();
    if(!raw){
      for(const city of cities)push(city,"Region");
    }else if(!raw.includes(",")){
      const base=norm || raw;
      if(/\d/.test(base) || base.length>=3){
        for(const city of cities)push(base+", "+city,"Region");
      }
    }else{
      const idx=raw.lastIndexOf(",");
      const prefix=normalizeAddress(raw.slice(0,idx));
      const tail=raw.slice(idx+1).trim().toLowerCase();
      if(prefix){
        for(const city of cities){
          if(!tail || city.toLowerCase().includes(tail))push(prefix+", "+city,"Region");
        }
      }
    }
    return out.slice(0,10);
  };
  const draw=()=>{
    updateHint();
    matches=buildMatches();
    if(!matches.length){menu.hidden=true;return;}
    menu.replaceChildren();
    matches.forEach((opt,i)=>{
      const row=document.createElement("div");
      row.className="comboOption"+(i===active?" isActive":"");
      row.setAttribute("role","option");
      const main=document.createElement("span");
      main.className="comboOptionMain";
      main.textContent=opt.tag+" · "+opt.label;
      row.append(main);
      const meta=document.createElement("span");
      meta.className="comboOptionMeta";
      meta.textContent=opt.tag;
      row.append(meta);
      row.onmousedown=e=>{
        e.preventDefault();
        input.value=opt.value;
        dirty=true;
        updateHint();
        menu.hidden=true;
      };
      menu.append(row);
    });
    menu.hidden=false;
    menu.classList.remove("openUp");
    const scope=input.closest("dialog") || input.closest("form");
    const rect=input.getBoundingClientRect();
    const bounds=scope ? scope.getBoundingClientRect() : {top:0,bottom:window.innerHeight};
    const spaceBelow=Math.min(bounds.bottom,window.innerHeight)-rect.bottom;
    const spaceAbove=rect.top-Math.max(bounds.top,0);
    const needed=Math.min(240,menu.scrollHeight||240)+16;
    menu.classList.toggle("openUp",(spaceBelow<260 && spaceAbove>=120) || (spaceBelow<needed && spaceAbove>spaceBelow));
  };
  input.addEventListener("focus",()=>{active=-1;draw();});
  input.addEventListener("input",()=>{active=-1;draw();});
  input.addEventListener("keydown",e=>{
    if(menu.hidden)return;
    if(e.key==="ArrowDown"){e.preventDefault();active=(active+1)%matches.length;draw();}
    else if(e.key==="ArrowUp"){e.preventDefault();active=(active-1+matches.length)%matches.length;draw();}
    else if(e.key==="Enter" && active>=0 && matches[active]){
      e.preventDefault();
      input.value=matches[active].value;
      dirty=true;
      updateHint();
      menu.hidden=true;
    }else if(e.key==="Escape"){menu.hidden=true;}
  });
  input.addEventListener("blur",()=>setTimeout(()=>{updateHint();menu.hidden=true;},120));
  input.form?.addEventListener("reset",()=>queueMicrotask(()=>{updateHint();menu.hidden=true;}));
  addressPickers.push(input);
}

// Segmented toggle helper for 12h / 24h
function bindSegmented(segEl, hiddenInput){
  const buttons=[...segEl.querySelectorAll("button[data-val]")];
  function setValue(val){
    const chosen=val==="24h"?"24h":"12h";
    hiddenInput.value=chosen;
    for(const btn of buttons)btn.setAttribute("aria-pressed",String(btn.dataset.val===chosen));
  }
  for(const btn of buttons){
    btn.onclick=()=>{dirty=true;setValue(btn.dataset.val);};
  }
  return {setValue};
}

const countryOptions=countries.map(code=>{
  const dial="+"+phone.getCountryCallingCode(code);
  const label=regionLabel(code);
  return {value:code,label,meta:dial,keywords:(label+" "+code+" "+dial+" "+phone.getCountryCallingCode(code)).toLowerCase()};
});

const setupCountryCombo=createCombobox({
  container:el("setupCountryCombo"),
  hiddenInput:el("setupCountry"),
  inputId:"setupCountryInput",
  placeholder:"Search country or calling code (e.g. United States, +1)",
  options:countryOptions,
  onChange:()=>{dirty=true;}
});
const setupTimezoneCombo=createCombobox({
  container:el("setupTimezoneCombo"),
  hiddenInput:el("setupTimezone"),
  inputId:"setupTimezoneInput",
  placeholder:"Search city, region, or zone (e.g. Pacific, Seattle, UTC-8)",
  options:timezoneOptions,
  onChange:()=>{dirty=true;}
});
const setupTimeSeg=bindSegmented(el("setupTimeFormatSeg"),el("setupTimeFormat"));

const countryCombo=createCombobox({
  container:el("countryCombo"),
  hiddenInput:el("country"),
  inputId:"countryInput",
  placeholder:"Search country or calling code",
  options:countryOptions
});
const timezoneCombo=createCombobox({
  container:el("timezoneCombo"),
  hiddenInput:el("timezone"),
  inputId:"timezoneInput",
  placeholder:"Search city, region, or zone",
  options:timezoneOptions
});
const timeSeg=bindSegmented(el("timeFormatSeg"),el("timeFormat"));
const ruleCatalogCombo=createCombobox({
  container:el("ruleCatalogCombo"),
  inputId:"ruleCatalogInput",
  placeholder:"Search app by name to fill package ID...",
  options:[],
  onChange:pkg=>{
    el("package").value=pkg || "";
    dirty=true;
  }
});

for(const formId of ["child","person"]){
  enhanceAddressInput(el(formId)?.elements?.address);
}

// Universal Direction 2 custom select picker (replaces native <select> visually)
const openSelectClosers=new Set();
function closeAllSelects(except){
  for(const close of [...openSelectClosers]){
    if(close!==except)close();
  }
}
document.addEventListener("mousedown",e=>{
  if(!e.target.closest?.(".selectPicker"))closeAllSelects();
});
document.addEventListener("keydown",e=>{
  if(e.key==="Escape" && openSelectClosers.size){
    const last=[...openSelectClosers].at(-1);
    e.preventDefault();
    e.stopPropagation();
    last(true);
  }
},true);

function extractSelectLabel(select){
  const explicit=select.getAttribute("aria-label");
  if(explicit && explicit.trim())return explicit.trim();
  const labelEl=(select.id && document.querySelector('label[for="'+CSS.escape(select.id)+'"]'))
    || select.closest("label");
  if(!labelEl)return "";
  const directText=[...labelEl.childNodes]
    .filter(n=>n.nodeType===Node.TEXT_NODE)
    .map(n=>n.textContent.trim())
    .filter(Boolean)
    .join(" ");
  if(directText)return directText;
  const clone=labelEl.cloneNode(true);
  clone.querySelectorAll("select,.selectPicker,input,button,textarea,.fieldHint,small").forEach(n=>n.remove());
  return clone.textContent.trim().replace(/\s+/g," ");
}

function enhanceSelect(select){
  if(!select || select.dataset.selectEnhanced || select.closest(".selectPicker"))return;
  select.dataset.selectEnhanced="1";
  const labelText=extractSelectLabel(select);

  const picker=document.createElement("div");
  picker.className="combo selectPicker";

  const trigger=document.createElement("button");
  trigger.type="button";
  trigger.className="selectTrigger";
  trigger.setAttribute("aria-haspopup","listbox");
  trigger.setAttribute("aria-expanded","false");
  if(labelText)trigger.setAttribute("aria-label",labelText);

  const triggerText=document.createElement("span");
  triggerText.className="selectTriggerText";
  const chevron=document.createElementNS("http://www.w3.org/2000/svg","svg");
  chevron.setAttribute("class","selectTriggerChevron");
  chevron.setAttribute("viewBox","0 0 24 24");
  chevron.setAttribute("fill","none");
  chevron.setAttribute("stroke","currentColor");
  chevron.setAttribute("stroke-width","2");
  chevron.setAttribute("stroke-linecap","round");
  chevron.setAttribute("stroke-linejoin","round");
  chevron.setAttribute("aria-hidden","true");
  const path=document.createElementNS("http://www.w3.org/2000/svg","path");
  path.setAttribute("d","m6 9 6 6 6-6");
  chevron.append(path);
  trigger.append(triggerText,chevron);

  const menu=document.createElement("div");
  menu.id="selmenu_"+Math.random().toString(36).slice(2,9);
  menu.className="comboMenu";
  menu.setAttribute("role","listbox");
  if(labelText)menu.setAttribute("aria-label",labelText+" options");
  menu.hidden=true;
  trigger.setAttribute("aria-controls",menu.id);

  const listWrap=document.createElement("div");
  let searchWrap=null, searchInput=null;
  let activeIndex=-1;
  let visibleOptions=[];

  const parent=select.parentNode;
  if(!parent)return;
  parent.insertBefore(picker,select);
  select.classList.add("nativeSelectHidden");
  select.tabIndex=-1;
  select.setAttribute("aria-hidden","true");
  picker.append(select,trigger,menu);

  const valueProto=Object.getOwnPropertyDescriptor(HTMLSelectElement.prototype,"value");
  const indexProto=Object.getOwnPropertyDescriptor(HTMLSelectElement.prototype,"selectedIndex");

  function syncTrigger(){
    const idx=indexProto.get.call(select);
    const chosen=idx>=0?select.options[idx]:select.options[0];
    triggerText.textContent=chosen?chosen.text:"";
    trigger.disabled=select.disabled;
    if(select.disabled && !menu.hidden)closeMenu(false);
  }

  function guardLabelEvent(node,allowFocus){
    node.addEventListener("mousedown",e=>{
      e.preventDefault();
      e.stopPropagation();
      if(allowFocus)node.focus();
    });
    node.addEventListener("click",e=>{
      e.preventDefault();
      e.stopPropagation();
    });
  }
  guardLabelEvent(menu,false);

  function ensureSearch(){
    if(searchWrap)return;
    searchWrap=document.createElement("div");
    searchWrap.className="selectSearchWrap";
    searchInput=document.createElement("input");
    searchInput.type="text";
    searchInput.className="selectSearchInput";
    searchInput.placeholder="Filter options...";
    searchInput.autocomplete="off";
    searchInput.setAttribute("aria-label","Filter options");
    guardLabelEvent(searchWrap,false);
    guardLabelEvent(searchInput,true);
    searchInput.addEventListener("input",()=>{
      activeIndex=0;
      renderOptions();
    });
    searchInput.addEventListener("keydown",e=>{
      if(e.key==="ArrowDown"){
        e.preventDefault();
        moveActive(1);
      }else if(e.key==="ArrowUp"){
        e.preventDefault();
        moveActive(-1);
      }else if(e.key==="Enter"){
        e.preventDefault();
        if(visibleOptions[activeIndex])chooseOption(visibleOptions[activeIndex]);
      }else if(e.key==="Escape"){
        e.preventDefault();
        e.stopPropagation();
        closeMenu(true);
      }
    });
    searchWrap.append(searchInput);
  }

  function updateActiveClass(){
    const rows=[...listWrap.children];
    rows.forEach((row,i)=>{
      row.classList.toggle("isActive",i===activeIndex);
      if(i===activeIndex)row.scrollIntoView({block:"nearest"});
    });
  }

  function moveActive(delta){
    if(!visibleOptions.length)return;
    let next=activeIndex;
    for(let step=0;step<visibleOptions.length;step++){
      next=(next+delta+visibleOptions.length)%visibleOptions.length;
      if(!visibleOptions[next].disabled){
        activeIndex=next;
        updateActiveClass();
        return;
      }
    }
  }

  function chooseOption(opt){
    if(!opt || opt.disabled)return;
    const prev=valueProto.get.call(select);
    valueProto.set.call(select,opt.value);
    syncTrigger();
    closeMenu(true);
    if(select.closest("#dashboard") && !select.closest("#unlock"))dirty=true;
    if(prev!==opt.value || select.onchange)select.dispatchEvent(new Event("change",{bubbles:true}));
  }

  function renderOptions(){
    const all=[...select.options];
    const showSearch=all.length>=7;
    if(showSearch){
      ensureSearch();
      if(!menu.contains(searchWrap))menu.prepend(searchWrap);
    }else if(searchWrap && menu.contains(searchWrap)){
      searchWrap.remove();
    }
    const q=showSearch && searchInput ? searchInput.value.trim().toLowerCase() : "";
    visibleOptions=all.filter(o=>!q || o.text.toLowerCase().includes(q) || o.value.toLowerCase().includes(q));
    listWrap.replaceChildren();
    if(!visibleOptions.length){
      const empty=document.createElement("div");
      empty.className="comboEmpty";
      empty.textContent="No matching options";
      listWrap.append(empty);
      activeIndex=-1;
    }else{
      const currentVal=valueProto.get.call(select);
      if(activeIndex<0 || activeIndex>=visibleOptions.length){
        const selIdx=visibleOptions.findIndex(o=>o.value===currentVal);
        activeIndex=selIdx>=0?selIdx:0;
      }
      visibleOptions.forEach((opt,idx)=>{
        const row=document.createElement("div");
        const isSelected=opt.value===currentVal;
        row.className="comboOption"+(isSelected?" isSelected":"")+(idx===activeIndex?" isActive":"");
        row.setAttribute("role","option");
        row.setAttribute("aria-selected",String(isSelected));
        if(opt.disabled)row.setAttribute("aria-disabled","true");
        const main=document.createElement("span");
        main.className="comboOptionMain";
        main.textContent=opt.text;
        row.append(main);
        if(isSelected){
          const ck=document.createElement("span");
          ck.className="comboCheck";
          ck.textContent="✓";
          row.append(ck);
        }
        row.addEventListener("mousedown",e=>{
          e.preventDefault();
          e.stopPropagation();
          chooseOption(opt);
        });
        row.addEventListener("click",e=>{
          e.preventDefault();
          e.stopPropagation();
        });
        listWrap.append(row);
      });
    }
    if(!menu.contains(listWrap))menu.append(listWrap);
  }

  function closeMenu(returnFocus=false){
    if(menu.hidden)return;
    menu.hidden=true;
    trigger.setAttribute("aria-expanded","false");
    openSelectClosers.delete(closeMenu);
    if(searchInput)searchInput.value="";
    activeIndex=-1;
    if(returnFocus && document.body.contains(trigger))trigger.focus();
  }

  function openMenu(){
    if(trigger.disabled)return;
    closeAllSelects(closeMenu);
    activeIndex=-1;
    renderOptions();
    menu.hidden=false;
    trigger.setAttribute("aria-expanded","true");
    openSelectClosers.add(closeMenu);
    if(searchWrap && menu.contains(searchWrap) && searchInput){
      queueMicrotask(()=>searchInput.focus());
    }else{
      updateActiveClass();
    }
  }

  trigger.addEventListener("click",e=>{
    e.preventDefault();
    e.stopPropagation();
    if(menu.hidden)openMenu();
    else closeMenu(false);
  });
  trigger.addEventListener("keydown",e=>{
    if(e.key==="ArrowDown"){
      e.preventDefault();
      if(menu.hidden)openMenu();
      else moveActive(1);
    }else if(e.key==="ArrowUp"){
      e.preventDefault();
      if(menu.hidden)openMenu();
      else moveActive(-1);
    }else if(e.key==="Enter" || e.key===" "){
      e.preventDefault();
      if(menu.hidden)openMenu();
      else if(visibleOptions[activeIndex])chooseOption(visibleOptions[activeIndex]);
    }else if(e.key==="Escape" && !menu.hidden){
      e.preventDefault();
      e.stopPropagation();
      closeMenu(true);
    }
  });

  Object.defineProperty(select,"value",{
    configurable:true,
    get(){return valueProto.get.call(this);},
    set(v){
      valueProto.set.call(this,v);
      syncTrigger();
      if(!menu.hidden)renderOptions();
    }
  });
  Object.defineProperty(select,"selectedIndex",{
    configurable:true,
    get(){return indexProto.get.call(this);},
    set(v){
      indexProto.set.call(this,v);
      syncTrigger();
      if(!menu.hidden)renderOptions();
    }
  });
  select.addEventListener("change",syncTrigger);

  const selectObserver=new MutationObserver(()=>{
    syncTrigger();
    if(!menu.hidden)renderOptions();
  });
  selectObserver.observe(select,{childList:true,attributes:true,subtree:true,characterData:true});
  syncTrigger();
}

function enhanceAllSelects(root=document){
  root.querySelectorAll?.("select").forEach(enhanceSelect);
}
const selectTreeObserver=new MutationObserver(mutations=>{
  for(const m of mutations){
    for(const node of m.addedNodes){
      if(node.nodeType!==Node.ELEMENT_NODE)continue;
      if(node.closest?.(".selectPicker"))continue;
      if(node.tagName==="SELECT")enhanceSelect(node);
      else node.querySelectorAll?.("select").forEach(enhanceSelect);
    }
  }
});
selectTreeObserver.observe(document.body,{childList:true,subtree:true});

let activePair=null, pairTimerId=null;
function clearPairTimer(){if(pairTimerId){clearInterval(pairTimerId);pairTimerId=null;}}
let homeCountry;
let editingLocale=null;
let editingParent=null;
let showSetupWhenReady=false;

const PROFILE_META={
  "Young Kids":{age:"Ages 6–9",desc:"Bedtime 7:30 PM · Opens 3:00 PM wkdy / 8:00 AM wknd · Approved apps only · App Stores blocked · Malware & adult DNS filter · Extra-time requests"},
  "Older Kids":{age:"Ages 10–12",desc:"Bedtime 8:30 PM · Opens 3:00 PM wkdy / 8:00 AM wknd · Approved apps & daily schedule · App Stores blocked · Malware & adult DNS filter · Time & app requests"},
  "Teens":{age:"Ages 13–17",desc:"Bedtime 10:00 PM · Opens 3:00 PM wkdy / 8:00 AM wknd · Flexible app rules & routines · App Stores blocked · Malware & adult DNS filter · Time, app & install requests"}
};
function syncProfileCards(){
  const current=el("profiles").value;
  for(const btn of el("profileCards").querySelectorAll(".profileCard")){
    const active=btn.dataset.profile===current;
    btn.classList.toggle("isSelected",active);
    btn.setAttribute("aria-pressed",String(active));
  }
}
function renderProfileCards(profiles){
  const box=el("profileCards");
  if(!box)return;
  box.replaceChildren();
  for(const name of profiles){
    const meta=PROFILE_META[name] || {age:"Preset",desc:"Age-appropriate starting defaults"};
    const btn=document.createElement("button");
    btn.type="button";
    btn.className="profileCard";
    btn.dataset.profile=name;
    btn.setAttribute("aria-pressed","false");
    const head=document.createElement("span");
    head.className="profileCardHead";
    const title=document.createElement("span");
    title.className="profileCardTitle";
    title.textContent=name;
    const age=document.createElement("span");
    age.className="profileCardAge";
    age.textContent=meta.age;
    head.append(title,age);
    const desc=document.createElement("span");
    desc.className="profileCardDesc";
    desc.textContent=meta.desc;
    btn.append(head,desc);
    btn.onclick=()=>{
      el("profiles").value=name;
      el("profiles").dispatchEvent(new Event("change",{bubbles:true}));
      syncProfileCards();
    };
    box.append(btn);
  }
  syncProfileCards();
}
el("profiles").addEventListener("change",syncProfileCards);
el("child").addEventListener("reset",()=>queueMicrotask(syncProfileCards));

function syncInviteRole(formId){
  const form=el(formId);
  if(!form)return;
  const isViewer=form.elements.role.value==="viewer";
  const fields=el(formId+"ContactFields");
  const note=el(formId+"ViewerNote");
  if(fields){
    fields.hidden=isViewer;
    fields.querySelectorAll("input").forEach(inp=>{
      inp.disabled=isViewer;
      if(isViewer && inp.type==="tel")inp.setCustomValidity("");
    });
  }
  if(note)note.hidden=!isViewer;
}
function inviteFields(form){
  const role=form.elements.role.value;
  const nameInput=form.elements.name;
  nameInput.value=nameInput.value.trim().toLowerCase();
  const base={name:nameInput.value,role};
  if(role==="viewer")return base;
  const fields=contactFields(form);
  if(!fields)return null;
  if(fields.fullName)base.fullName=fields.fullName.trim().replace(/\s+/g," ");
  if(fields.number){
    base.number=fields.number;
    if(fields.suggestedCountry)base.suggestedCountry=fields.suggestedCountry;
  }
  return base;
}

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
  hint.classList.toggle("isError",!!error);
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
for(const form of ["child","person","setupParent","setupInvite","invite"].map(el)){
  const input=form.elements.number;
  const hint=document.createElement("span");
  hint.id=form.id+"NumberHint";
  hint.className="fieldHint";
  input.closest("label").append(hint);
  input.setAttribute("aria-describedby",hint.id);
  input.oninput=()=>numberPreview(input);
  form.addEventListener("reset",()=>queueMicrotask(()=>{
    numberPreview(input);
    if(form.id==="setupInvite" || form.id==="invite")syncInviteRole(form.id);
  }));
}
for(const formId of ["setupInvite","invite"]){
  const form=el(formId);
  form.elements.role.addEventListener("change",()=>syncInviteRole(formId));
  form.elements.name.addEventListener("blur",()=>{
    form.elements.name.value=form.elements.name.value.trim().toLowerCase();
  });
  syncInviteRole(formId);
}
const accessNameInput=el("access").elements.name;
accessNameInput.addEventListener("blur",()=>{
  accessNameInput.value=accessNameInput.value.trim().toLowerCase();
});

el("countryForm").onsubmit=async e=>{
  e.preventDefault();
  if(!el("country").value)return;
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
    for(const id of ["child","person","setupParent","setupInvite","invite"]){
      const input=el(id).elements.number;
      if(input.value && !input.value.trim().startsWith("+"))input.value=numberPreview(input).number;
    }
  }
  homeCountry=next;
  el("countrySettings").hidden=!s.available || s.role==="viewer";
  countryCombo.setValue(homeCountry || "");
  el("countrySummary").textContent=homeCountry?"Home country · "+regionLabel(homeCountry)+(s.contactCountry?"":" · Suggested"):"Choose a family home country";
  el("localeSettings").hidden=!s.available || s.role==="viewer";
  const tz=s.timezone || browserZone;
  timezoneCombo.setValue(tz);
  timeSeg.setValue(s.timeFormat || "12h");
  const tzDisplay=formatTimezoneLabel(tz) || "Phone local";
  el("localeSummary").textContent="Time zone & clock · "+tzDisplay+" · "+(s.timeFormat==="24h"?"24-hour":"12-hour");
  for(const id of ["child","setupParent","setupInvite","invite"])numberPreview(el(id).elements.number);
}
function renderAddressSuggestions(s){
  const addresses=new Set();
  for(const c of Object.values(s.familyCards||{}))if(c.address)addresses.add(c.address);
  for(const c of s.contacts||[])if(c.address)addresses.add(c.address);
  addressOptions=[...addresses].sort();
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
    if(dirty || el("unlock").open || el("network").open || el("builder").open || el("editor").open || el("confirm").open || !el("notice").hidden || !el("rules").hidden ||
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

function updateSetupSections(s){
  const localeSaved=Boolean(s.timezone || s.contactCountry);
  const own=s.familyCards?.["parent:"+s.user];
  const parentSaved=Boolean(own?.number);
  const extraMembers=(s.members||[]).filter(([,r])=>r!=="owner");

  const showLocaleForm=editingLocale===true || (!localeSaved && editingLocale!==false);
  const showParentForm=editingParent===true || (!parentSaved && editingParent!==false);

  const tz=s.timezone || browserZone;
  const tzLabel=formatTimezoneLabel(tz);
  const countryCode=homeCountry || "US";
  const fmtLabel=s.timeFormat==="24h"?"24-hour":"12-hour";

  el("setupLocaleSummary").hidden=showLocaleForm;
  el("setupLocale").hidden=!showLocaleForm;
  el("setupLocaleCard").classList.toggle("isCollapsed",!showLocaleForm);
  el("setupLocaleSummaryText").textContent=[
    s.contactCountry?regionLabel(s.contactCountry):regionLabel(countryCode),
    tzLabel,
    fmtLabel
  ].filter(Boolean).join(" · ");

  if(!el("setupLocale").contains(document.activeElement) && !dirty){
    setupCountryCombo.setValue(homeCountry || "US");
    setupTimezoneCombo.setValue(tz);
    setupTimeSeg.setValue(s.timeFormat || "12h");
  }

  el("setupParentSummary").hidden=showParentForm;
  el("setupParent").hidden=!showParentForm;
  el("setupParentCard").classList.toggle("isCollapsed",!showParentForm);
  el("setupParentStatus").textContent=own?.number
    ? "Saved · "+own.name+" · "+displayNumber(own.number)
    : "Add your name and phone number so your child can reach you.";
  if(own && !el("setupParent").contains(document.activeElement) && !dirty){
    el("setupParent").elements.name.value=own.name;
    el("setupParent").elements.number.value=displayNumber(own.number);
  }
  numberPreview(el("setupParent").elements.number);

  // Update vertical step checklist rail
  const setRail=(id,done,current,badge,sub)=>{
    const item=el(id);
    item.classList.toggle("isDone",done);
    item.classList.toggle("isCurrent",current);
    el(id+"Badge").textContent=done?"✓":badge;
    el(id+"Sub").textContent=sub;
  };
  setRail("railLocale",localeSaved && !showLocaleForm,showLocaleForm,"1",
    localeSaved?(regionLabel(s.contactCountry || countryCode)+" · "+fmtLabel):"Country, timezone & clock");
  setRail("railParent",parentSaved && !showParentForm,!showLocaleForm && showParentForm,"2",
    parentSaved?(own.name+" · Saved"):"Name & phone number");
  setRail("railGuardians",extraMembers.length>0,!showLocaleForm && !showParentForm,"3",
    extraMembers.length?(extraMembers.length+" added"):"Optional co-parents");
}

el("editSetupLocale").onclick=()=>{
  editingLocale=true;
  updateSetupSections(state);
  el("setupCountryInput").focus();
};
el("editSetupParent").onclick=()=>{
  editingParent=true;
  updateSetupSections(state);
  el("setupParent").elements.name.focus();
};
el("railLocale").onclick=()=>{
  editingLocale=true;
  updateSetupSections(state);
  el("setupLocaleCard").scrollIntoView({behavior:"smooth",block:"nearest"});
  el("setupCountryInput").focus();
};
el("railParent").onclick=()=>{
  editingParent=true;
  updateSetupSections(state);
  el("setupParentCard").scrollIntoView({behavior:"smooth",block:"nearest"});
  el("setupParent").elements.name.focus();
};
el("railGuardians").onclick=()=>{
  el("setupInviteCard").scrollIntoView({behavior:"smooth",block:"nearest"});
  el("setupInvite").elements.name.focus();
};

function render(s) {
  const p = s.plan;
  el("welcome").hidden = !!p;
  el("welcomeHeader").hidden = !!p;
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
  const av=el("accountAvatar");
  if(av)av.textContent=(s.user||"P").slice(0,2).toUpperCase();
  const savedEmail=s.accountEmail||"";
  if(el("recoveryEmailSummary")){
    el("recoveryEmailSummary").textContent=savedEmail?
      "Passphrase reset links are sent to "+savedEmail+".":
      "Add an email address so you can reset your passphrase anytime.";
  }
  if(el("recoveryEmailInput") && document.activeElement!==el("recoveryEmailInput") && savedEmail){
    el("recoveryEmailInput").value=savedEmail;
  }
  if(el("textPortalLink")){
    const smsPhone=s.accountPhone||"";
    el("textPortalLink").href="sms:"+smsPhone+"?body="+encodeURIComponent("Family Phone web console: "+location.origin+"/");
  }
  for(const id of ["parents","billing"]) document.querySelector('[data-tab="'+id+'"]').hidden=!owner || (id==="billing" && isEmbeddedApp);
  el("notice").hidden=!(s.recovery || s.invitation);
  el("once").textContent=s.recovery || s.invitation || "";
  el("instructions").textContent=s.invitation?"Share this one-use code privately with the invited parent. It expires in 24 hours.":
    "Save your one-use recovery code now. We cannot show it again.";
  delete s.recovery;
  delete s.invitation;
  el("members").replaceChildren();
  for (const [name,role,expires] of s.members || []) {
    const row=document.createElement("article");
    const card=s.familyCards?.["parent:"+name];
    const details=[
      name+" · "+role,
      card && card.name && card.name!==name ? card.name : "",
      card?.number ? displayNumber(card.number) : "",
      expires?"invitation pending":""
    ].filter(Boolean).join(" · ");
    append(row,"div",details);
    const btns=append(row,"div","");
    btns.className="btnRow";
    if(!expires && role!=="viewer" && s.available)
      control(btns,"Edit contact",()=>editPerson("parent:"+name),"quiet smallBtn");
    if(role!=="owner"){
      control(btns,expires?"Revoke invitation":"Remove access",()=>confirmAction("Remove "+name+"?","This ends access immediately and removes their linked family contact and number.","Remove",()=>send("remove",{name})),"danger smallBtn");
    }
    el("members").append(row);
  }
  const trial = p.kind === "trial";
  const end = date(p.end);
  const renewPrice = p.amount || (p.interval === "monthly" ? (s.monthlyPrice || 299) : (s.annualPrice || s.price));
  const summary = !owner ? (s.available?"Family access active":"Cloud access ended") : !s.available ? "Cloud access ended. You can still export your data." :
    trial ? "Free trial ends " + end + ". No automatic charge." :
    (p.renew ? "Renews for " + money(renewPrice) + (p.interval === "monthly" ? "/mo" : "/yr") + " on " : "Renewal off. Access ends ") + end + ".";
  el("status").textContent = el("term").textContent = summary;
  if(owner){
    const isPlay = p.source === "google_play";
    el("deleteFamily").hidden=s.available && !trial;
    if(el("subscribeMonthly")) el("subscribeMonthly").hidden = !trial;
    el("subscribe").hidden = !trial;
    el("stop").hidden = isPlay || !s.available || !p.renew;
    el("cancel").hidden = isPlay || !s.available || trial;
    el("value").textContent = isPlay ?
      "Billed through Google Play. Manage or cancel anytime in Google Play → Payments & subscriptions; access continues through " + end + ". Refunds follow Google Play's refund policy." :
      p.cancelled !== null ? "Refund issued · " + money(p.returned) :
      trial ? "No card on file. Unlimited kids phones (fair use)." : s.available ? "Access continues through " + end + " when renewal is turned off. Immediate cancel quote · " + money(s.quote) : "";
  }
  renderCountry(s);
  renderAddressSuggestions(s);
  updateIosBanner();
  renderGuidedWizard(s);
  const kids = Object.keys(s.children);
  const onboarding = owner && s.available && !kids.length;
  if(onboarding)showSetupWhenReady=false;
  const toggleBtn=el("toggleSetup");
  const canRevisit=owner && s.available && kids.length>0;
  if(toggleBtn){
    toggleBtn.hidden=!canRevisit;
    toggleBtn.textContent=showSetupWhenReady?"Hide household settings":"Household & time settings";
    toggleBtn.setAttribute("aria-expanded",String(showSetupWhenReady));
  }
  const showSetup=onboarding || (canRevisit && showSetupWhenReady);
  el("setup").hidden = !showSetup;
  el("setupContinue").textContent = onboarding ? "Continue to Step 2: Add a child →" : "Done";
  el("childHeading").textContent = onboarding ? "Step 2 · Add a child" : "Add a child";
  if(showSetup){
    updateSetupSections(s);
    el("setupMembers").replaceChildren();
    for(const [name,role,expires] of (s.members||[]).filter(([,r])=>r!=="owner")){
      const row=append(el("setupMembers"),"article","");
      const card=s.familyCards?.["parent:"+name];
      const details=[
        name+" · "+role,
        card && card.name && card.name!==name ? card.name : "",
        card?.number ? displayNumber(card.number) : "",
        expires?"invitation pending":""
      ].filter(Boolean).join(" · ");
      append(row,"span",details);
      control(row,expires?"Revoke invitation":"Remove access",()=>confirmAction("Remove "+name+"?",
        "This ends access immediately and removes their linked family contact and number.","Remove",()=>send("remove",{name})),"danger smallBtn");
    }
  }
  el("restore").hidden = !owner || !s.available || !s.canRestore;
  el("restoreHelp").hidden = !owner || !s.available || s.canRestore;
  el("child").hidden = !s.available || s.role==="viewer";
  const previousProfile=el("profiles").value;
  el("profiles").replaceChildren(...s.profiles.map(name => new Option(name,name)));
  if(s.profiles.includes(previousProfile))el("profiles").value=previousProfile;
  renderProfileCards(s.profiles);
  function cards(id, rows) {
    el(id).replaceChildren(...rows.map(text => {
      const card = document.createElement("article");
      card.textContent = text;
      return card;
    }));
  }
  familyControls(s,kids);
  renderStudio(s);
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
  if(el("welcomeError"))el("welcomeError").textContent = "";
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
    const msg = op==="scheduleDecision" || op==="requestDecision" ?
      "Decision unconfirmed. Refresh to check for an expired request, policy change or another parent’s reply." :
      op==="parentAccess" ?
      "Approval wasn’t confirmed. Refresh to check the request, then verify your passphrase. Requests expire after two minutes." :
      ["register","join","login","recover","completeRecovery"].includes(op) ?
      (op==="completeRecovery"?"This reset link is invalid or expired. Request a new reset link.":"Check your username, passphrase and any code. After five failed attempts, wait five minutes.") : ["child","editChild","parentContact","contact"].includes(op) ? "Check for a duplicate name or number. Use a valid email and include the country code with the phone number." :
      "Couldn’t confirm this change. Refresh to check the latest status before trying again.";
    el("error").textContent = msg;
    if(!state?.plan && el("welcomeError")) el("welcomeError").textContent = msg;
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
let resetToken=new URLSearchParams(location.search).get("reset")||"";
if(resetToken){
  history.replaceState(null,"",location.pathname);
  if(el("welcomeCard"))el("welcomeCard").hidden=true;
  if(el("resetCard"))el("resetCard").hidden=false;
}
if(el("resetCancel"))el("resetCancel").onclick=()=>{
  resetToken="";
  el("resetCard").hidden=true;
  el("welcomeCard").hidden=false;
};
if(el("resetForm"))el("resetForm").onsubmit=async e=>{
  e.preventDefault();
  const phrase=el("resetPhrase").value;
  const confirmVal=el("resetConfirm").value;
  el("resetError").textContent="";
  if(phrase.length<8){el("resetError").textContent="Use at least 8 characters.";return;}
  if(phrase!==confirmVal){el("resetError").textContent="Passphrases do not match.";return;}
  if(await send("completeRecovery",{token:resetToken,phrase})){
    resetToken="";
    el("resetForm").reset();
    el("resetCard").hidden=true;
    el("welcomeCard").hidden=false;
  }else{
    el("resetError").textContent=el("welcomeError")?.textContent||"Reset link invalid or expired.";
  }
};
if(el("forgotSend"))el("forgotSend").onclick=async ()=>{
  const identifier=el("forgotInput").value.trim();
  const status=el("forgotStatus");
  if(!identifier){status.textContent="Enter your username, email, or mobile number.";return;}
  el("forgotSend").disabled=true;
  status.textContent="Sending…";
  try{
    const res=await fetch("api",{method:"POST",headers:{"Content-Type":"application/json"},
      body:JSON.stringify({op:"requestRecovery",identifier})});
    if(res.ok){
      status.textContent="If an account matches, a 15-minute reset link has been emailed.";
    }else if(res.status===429){
      status.textContent="Too many requests. Please wait five minutes.";
    }else{
      status.textContent="Could not send reset email right now. Please try again.";
    }
  }catch{
    status.textContent="Could not send reset email right now. Please try again.";
  }finally{
    el("forgotSend").disabled=false;
  }
};
if(el("recoveryEmailForm"))el("recoveryEmailForm").onsubmit=async e=>{
  e.preventDefault();
  const email=el("recoveryEmailInput").value.trim();
  const status=el("recoveryEmailStatus");
  status.textContent="";
  if(await send("setEmail",{email})){
    status.textContent="Saved recovery email.";
  }
};
el("access").onsubmit=async e=>{
  e.preventDefault();
  const nameInput=el("access").elements.name;
  nameInput.value=nameInput.value.trim();
  const fields=Object.fromEntries(new FormData(el("access")));
  if(e.submitter.value==="login"){
    fields.identifier=fields.name;
  }else{
    fields.name=fields.name.toLowerCase();
  }
  if(await send(e.submitter.value,fields)) el("access").reset();
};
el("invite").onsubmit=async e=>{
  e.preventDefault();
  const payload=inviteFields(el("invite"));
  if(payload && await send("invite",payload)) el("invite").reset();
};
el("setupLocale").onsubmit=async e=>{
  e.preventDefault();
  const payload={timezone:el("setupTimezone").value.trim() || browserZone,timeFormat:el("setupTimeFormat").value};
  if(el("setupCountry").value)payload.country=el("setupCountry").value;
  if(await send("preferences",payload)){
    editingLocale=false;
    updateSetupSections(state);
    if(!state.familyCards?.["parent:"+state.user]?.number){
      el("setupParent").elements.name.focus();
    }
  }
};
el("setupParent").onsubmit=async e=>{
  e.preventDefault();
  const data=contactFields(e.target);
  if(data && await send("parentContact",{...data,parent:state.user})){
    editingParent=false;
    updateSetupSections(state);
  }
};
el("setupInvite").onsubmit=async e=>{
  e.preventDefault();
  const payload=inviteFields(el("setupInvite"));
  if(payload && await send("invite",payload)) el("setupInvite").reset();
};
el("setupContinue").onclick=()=>{
  if(state && Object.keys(state.children||{}).length>0){
    showSetupWhenReady=false;
    render(state);
    return;
  }
  el("child").scrollIntoView({behavior:"smooth",block:"start"});
  el("child").elements.name.focus();
};
el("toggleSetup").onclick=()=>{
  showSetupWhenReady=!showSetupWhenReady;
  render(state);
  if(showSetupWhenReady)el("setup").scrollIntoView({behavior:"smooth",block:"start"});
};
el("hide").onclick=()=>{el("notice").hidden=true; el("once").textContent="";};
el("logout").onclick=()=>send("logout");
el("child").onsubmit=async e=>{
  e.preventDefault();
  const fields=contactFields(e.target);
  if(fields && await send("child",fields))el("child").reset();
};
if(el("subscribeMonthly")) el("subscribeMonthly").onclick=()=>confirmAction("Start monthly subscription?",
  "Unlimited kids phones (fair use). $2.99/month. Cancel anytime to stop renewal; access continues through the end of your billing period.",
  "Start $2.99/month",()=>send("subscribe",{interval:"monthly",accept:true}));
el("subscribe").onclick=()=>confirmAction("Start annual subscription?",
  "Unlimited kids phones (fair use). $19.99/year. Cancel anytime to stop renewal; access continues through the end of your billing period.",
  "Start $19.99/year",()=>send("subscribe",{interval:"annual",accept:true}));
el("stop").onclick=()=>send("stop_renewal");
el("cancel").onclick=async()=>{
  if(!await send("read") || !state.available) return;
  const quote=state.quote;
  confirmAction("Cancel your subscription?",
    "Cloud access ends immediately. Paired child phones automatically release kiosk restrictions on their next sync. Your prorated refund is "+money(quote)+".",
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
  if(!file || file.size>1450000){el("error").textContent="Choose a Family Phone backup under 1.45 MB.";return;}
  if(await send("import",{archive:await file.text(),archivePhrase:el("archivePhrase").value})){
    el("archivePhrase").value="";
    el("archive").value="";
    tab("family");
  }
};
enhanceAllSelects();
tab("family");
send("read");

function append(parent,kind,text){
  const node=document.createElement(kind);
  node.textContent=text;
  parent.append(node);
  return node;
}
function control(parent,text,action,className=""){
  const button=append(parent,"button",text);
  button.type="button";
  if(className)button.className=className;
  button.onclick=action;
  return button;
}
const networkReport={
  pending:"Network · Waiting for a current phone report",
  ordinary:"Network · Ordinary installs cannot enforce DNS or VPN lockdown.",
  unknown:"Network · Incomplete report. Update the app and sync.",
  setup:isChildParentEmbedded
    ? "Network · Setup needed. Tap This phone at the top of the screen to apply network settings."
    : "Network · Setup needed. Open parent mode on this phone to apply network settings.",
  review:isChildParentEmbedded
    ? "Network · Check the saved setup under This phone above. Managed kids mode pauses apps until settings match or a parent restores them."
    : "Network · Check the saved setup in parent mode. Managed kids mode pauses apps until settings match or a parent restores them.",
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
  append(form,"span","A shorter maximum cancels longer approvals awaiting use. Sessions already open keep their original deadline.").className="fieldHint";
  append(form,"button","Save parent timers").type="submit";
  form.onsubmit=async event=>{
    event.preventDefault();
    const changes=Object.fromEntries([...new FormData(form)].map(([key,value])=>[key,value===""?null:Number(value)]));
    await send("rules",{child,changes,revision:s.revision});
  };
}

const WP_COLOR_HEX={teal:"#004541",amber:"#d97706",blue:"#2563eb",purple:"#7c3aed",slate:"#475569"};
const WP_DAY_LABELS=["S","M","T","W","T","F","S"];
const WP_DAY_ORDER=[1,2,3,4,5,6,0]; // Mon..Sun display order (0=Sun..6=Sat storage)
const WP_DAY_NAMES=["Sun","Mon","Tue","Wed","Thu","Fri","Sat"];

function wpFormatDays(days){
  if(!days||!days.length) return "No days";
  const sorted=[...days].sort((a,b)=>a-b).join(",");
  if(sorted==="1,2,3,4,5") return "Mon–Fri";
  if(sorted==="0,6") return "Sat–Sun";
  if(sorted==="0,1,2,3,4") return "Sun–Thu";
  if(sorted==="5,6") return "Fri–Sat";
  if(sorted==="0,1,2,3,4,5,6") return "Every day";
  return days.map(d=>WP_DAY_NAMES[d]).join(", ");
}

function wpActiveAt(policies, day, hour){
  const hhmm=String(hour).padStart(2,"0")+":30";
  const prevDay=(day+6)%7;
  const fallback=policies.find(p=>p.isDefault)||policies[0];
  for(const pol of policies){
    if(pol.isDefault) continue;
    for(const win of (pol.windows||[])){
      const s=win.start||"00:00", e=win.end||"00:00";
      const days=win.days||[];
      const hasToday=days.includes(day);
      const hasPrev=days.includes(prevDay);
      const hit=s<e ? (hasToday && hhmm>=s && hhmm<e) : ((hasToday && hhmm>=s) || (hasPrev && hhmm<e));
      if(hit) return pol;
    }
  }
  return fallback;
}

function openPolicyEditor(s, child, existingPol){
  const dlg=el("policyEditorDialog");
  if(!dlg) return;
  const list=(s.weeklyPolicies?.[child]||[]).map(p=>({...p,apps:[...(p.apps||[])],windows:(p.windows||[]).map(w=>({...w,days:[...(w.days||[])]}))}));
  const isNew=!existingPol;
  const draft=existingPol ? {...existingPol,apps:[...(existingPol.apps||[])],windows:(existingPol.windows||[]).map(w=>({...w,days:[...(w.days||[])]}))} :
    {id:"pol-"+Date.now().toString(36).slice(-6),name:"",color:"amber",isDefault:false,apps:["com.samsung.android.dialer","com.sec.android.app.clockpackage"],windows:[{days:[1,2,3,4,5],start:"15:00",end:"17:00"}]};
  el("policyEditorTitle").textContent=isNew?"Add Policy":"Edit Policy";
  el("wpName").value=draft.name||"";
  el("wpError").textContent="";
  const selectedColor={val:draft.color||"teal"};
  const colorsHost=el("wpColors");
  colorsHost.replaceChildren();
  for(const c of ["teal","amber","blue","purple","slate"]){
    const btn=document.createElement("button");
    btn.type="button";
    btn.className="wpColorDot"+(c===selectedColor.val?" isSelected":"");
    btn.style.background=WP_COLOR_HEX[c];
    btn.setAttribute("aria-label",c);
    btn.onclick=()=>{
      selectedColor.val=c;
      colorsHost.querySelectorAll(".wpColorDot").forEach(b=>b.classList.toggle("isSelected",b===btn));
    };
    colorsHost.append(btn);
  }
  const appSet=new Set(draft.apps||[]);
  const installed=s.installedApps?.[child]||{};
  const cat=fullCatalog(s);
  const allPkgs=new Map();
  for(const [pkg,title] of Object.entries(installed)) allPkgs.set(pkg,title);
  for(const pkg of (draft.apps||[])) if(!allPkgs.has(pkg)) allPkgs.set(pkg,cat[pkg]||pkg.split(".").pop()||pkg);
  for(const pkg of Object.keys(s.rules[child]?.apps||{})) if(!allPkgs.has(pkg)) allPkgs.set(pkg,cat[pkg]||pkg.split(".").pop()||pkg);
  const grid=el("wpAppsGrid");
  grid.replaceChildren();
  for(const [pkg,title] of [...allPkgs.entries()].sort((a,b)=>a[1].localeCompare(b[1]))){
    const tile=document.createElement("button");
    tile.type="button";
    tile.className="wpAppTile"+(appSet.has(pkg)?" isOn":"");
    append(tile,"span",(title[0]||"A").toUpperCase()).className="wpAppTileGlyph";
    append(tile,"span",title.replace(/\s*\((Google|Samsung)\)$/,""));
    tile.onclick=()=>{
      if(appSet.has(pkg)) appSet.delete(pkg); else appSet.add(pkg);
      tile.classList.toggle("isOn",appSet.has(pkg));
    };
    grid.append(tile);
  }
  const schedSec=el("wpScheduleSection");
  const defNote=el("wpDefaultNote");
  schedSec.hidden=!!draft.isDefault;
  defNote.hidden=!draft.isDefault;
  const daySet=new Set(draft.windows?.[0]?.days||[1,2,3,4,5]);
  const daysHost=el("wpDaysRow");
  daysHost.replaceChildren();
  for(const d of WP_DAY_ORDER){
    const btn=document.createElement("button");
    btn.type="button";
    btn.className="wpDayBtn"+(daySet.has(d)?" isOn":"");
    btn.textContent=WP_DAY_LABELS[d];
    btn.onclick=()=>{
      if(daySet.has(d)) daySet.delete(d); else daySet.add(d);
      btn.classList.toggle("isOn",daySet.has(d));
    };
    daysHost.append(btn);
  }
  el("wpStart").value=draft.windows?.[0]?.start||"08:00";
  el("wpEnd").value=draft.windows?.[0]?.end||"15:00";
  const delBtn=el("wpDeleteBtn");
  delBtn.hidden=isNew || !!draft.isDefault;
  delBtn.onclick=async()=>{
    const next=list.filter(p=>p.id!==draft.id);
    if(await send("saveWeeklyPolicies",{child,policies:next})) dlg.close();
  };
  el("wpCancelBtn").onclick=()=>dlg.close();
  el("policyEditorForm").onsubmit=async e=>{
    e.preventDefault();
    const name=el("wpName").value.trim();
    if(!name){el("wpError").textContent="Enter a policy name.";return;}
    const nextPol={
      id:draft.id,
      name,
      color:selectedColor.val,
      isDefault:!!draft.isDefault,
      apps:[...appSet].slice(0,80),
      windows:draft.isDefault ? [] : [{days:[...daySet].sort((a,b)=>a-b),start:el("wpStart").value,end:el("wpEnd").value}],
    };
    if(!nextPol.isDefault){
      if(!nextPol.windows[0].days.length){el("wpError").textContent="Pick at least one day.";return;}
      if(nextPol.windows[0].start===nextPol.windows[0].end){el("wpError").textContent="Start and end times must differ.";return;}
    }
    const next=isNew ? [...list,nextPol] : list.map(p=>p.id===draft.id?nextPol:p);
    if(await send("saveWeeklyPolicies",{child,policies:next})) dlg.close();
  };
  dlg.showModal();
}

function renderWeeklyPolicies(host, s, child, edit){
  const policies=s.weeklyPolicies?.[child]||[];
  if(!policies.length) return;
  const wrap=append(host,"div","");
  wrap.className="weeklyPolicyWrap";
  const head=append(wrap,"div","");
  head.className="weeklyPolicyHead";
  append(head,"h3","Policies & Weekly Schedule");
  if(edit) control(head,"+ Add Policy",()=>openPolicyEditor(s,child,null),"smallBtn");
  const pills=append(wrap,"div","");
  pills.className="weeklyPolicyPills";
  for(const pol of policies){
    const pill=append(pills,"span",pol.name+(pol.isDefault?" (Default)":"")+" · "+(pol.apps?.length||0)+" apps");
    pill.className="wpPill wp-"+(pol.color||"teal");
  }
  const gWrap=append(wrap,"div","");
  gWrap.className="weeklyGridWrap";
  const grid=append(gWrap,"div","");
  grid.className="weeklyGrid";
  append(grid,"div","");
  for(const d of WP_DAY_ORDER){
    append(grid,"div",WP_DAY_NAMES[d]).className="wgDayHead";
  }
  const is24=s.timeFormat==="24h";
  for(let h=7;h<=22;h++){
    const hhmm=String(h).padStart(2,"0")+":00";
    const lbl=h%3===1||h===22 ? (is24 ? String(h).padStart(2,"0") : ((h%12||12)+(h<12?"a":"p"))) : "";
    append(grid,"div",lbl).className="wgHourLbl";
    for(const d of WP_DAY_ORDER){
      const activePol=wpActiveAt(policies,d,h);
      const cell=document.createElement("div");
      cell.className="wgCell wp-"+(activePol?.color||"teal");
      cell.title=WP_DAY_NAMES[d]+" "+formatClock(hhmm)+" · "+(activePol?.name||"Everyday");
      if(edit && activePol) cell.onclick=()=>openPolicyEditor(s,child,activePol);
      grid.append(cell);
    }
  }
  const cards=append(wrap,"div","");
  cards.className="weeklyPolicyCards";
  for(const pol of policies){
    const btn=document.createElement("button");
    btn.type="button";
    btn.className="wpCard";
    const left=append(btn,"div","");
    left.className="wpCardLeft";
    const title=append(left,"div","");
    title.className="wpCardTitle";
    const dot=append(title,"span","");
    dot.className="wpCardDot";
    dot.style.background=WP_COLOR_HEX[pol.color||"teal"];
    append(title,"span",pol.name);
    const meta=pol.isDefault ? "Default · "+(pol.apps?.length||0)+" apps" :
      (pol.windows||[]).map(w=>wpFormatDays(w.days)+" "+formatClock(w.start)+"–"+formatClock(w.end)).join(", ")+" · "+(pol.apps?.length||0)+" apps";
    append(left,"div",meta).className="wpCardMeta";
    append(btn,"span","›").className="muted";
    if(edit) btn.onclick=()=>openPolicyEditor(s,child,pol);
    cards.append(btn);
  }
}

function editRules(child,rules){
  const form=el("rules");
  form.hidden=false;
  el("ruleTitle").textContent=child+" · Daily routine";
  el("ruleError").textContent="";
  const apps={...rules.apps};
  for(const name of ["weekdayStart","weekendStart","end"]) form.elements[name].value=rules[name];
  const catalogEntries=Object.entries(fullCatalog(state))
    .sort((a,b)=>a[1].localeCompare(b[1]))
    .map(([pkg,title])=>({value:pkg,label:title,meta:pkg,keywords:(title+" "+pkg).toLowerCase()}));
  ruleCatalogCombo.setOptions(catalogEntries);
  ruleCatalogCombo.setValue("");
  const picks=el("ruleQuickPicks");
  if(picks){
    picks.replaceChildren();
    const installedForChild=state.installedApps?.[child];
    const quickSource=installedForChild && Object.keys(installedForChild).length
      ? Object.entries(installedForChild).sort((a,b)=>
          (apps[b[0]]==="allow"?1:0)-(apps[a[0]]==="allow"?1:0) ||
          a[1].localeCompare(b[1]) || a[0].localeCompare(b[0]))
      : Object.entries(COMMON_APPS_CATALOG);
    for(const [pkg,title] of quickSource.slice(0,24)){
      const chip=control(picks,title,()=>{
        el("package").value=pkg;
        el("ruleError").textContent="";
        dirty=true;
        el("mode").focus();
      },"quickPickChip");
      chip.title=pkg;
    }
  }
  el("package").value="";
  el("appList").replaceChildren();
  const catalog=fullCatalog(state);
  for(const [pkg,mode] of Object.entries(apps)){
    const row=append(el("appList"),"div",(catalog[pkg]?catalog[pkg]+" ("+pkg+")":pkg)+" · "+mode+" ");
    control(row,"Remove",()=>{delete apps[pkg];row.remove();},"quiet smallBtn");
  }
  form.onsubmit=e=>{
    e.preventDefault();
    const pkg=el("package").value.trim();
    const mode=el("mode").value;
    if(pkg && (mode==="allow" || mode==="ask") && BLOCKED_APP_STORES.has(pkg)){
      el("ruleError").textContent=APP_STORE_MESSAGE;
      el("package").focus();
      return;
    }
    el("ruleError").textContent="";
    const changes=Object.fromEntries(new FormData(form));
    changes.apps=pkg?{...apps,[pkg]:mode}:apps;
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
  append(row,"p","Request expires at "+new Date(item.until*1000).toLocaleTimeString()+". Only approve while holding this phone.").className="muted";
  const fields={request,...item};
  const btns=append(row,"div","");
  btns.className="btnRow";
  control(btns,"Review parent access",()=>{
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
  control(btns,"Decline parent access",()=>send("parentAccess",{...fields,approve:false}),"quiet");
}
const phoneReports=new Map();
function addHealthBadge(grid,label,stateKind){
  const item=append(grid,"div","");
  item.className="healthItem";
  const dot=append(item,"span","");
  dot.className="healthDot "+(stateKind==="ok"?"ok":stateKind==="warn"?"warn":"mutedDot");
  append(item,"span",label);
}
function phoneReport(card,s,device,d){
  const head=append(card,"div","");
  head.className="panelSubhead";
  const statusPill=append(head,"span",device.slice(-6)+" · "+d.status);
  const kioskGood=typeof d.status==="string" && d.status.toLowerCase().includes("locked kiosk");
  const inParentMode=d.status==="Parent mode";
  statusPill.className="pill mono "+(kioskGood?"ok":inParentMode?"warn":d.confirmed?"warn":"mutedPill");

  const diag=document.createElement("details");
  diag.dataset.report="diagnostics";
  append(diag,"summary","Detailed device checks");

  if(d.confirmed){
    const healthGrid=append(card,"div","");
    healthGrid.className="healthPillGrid";
    addHealthBadge(healthGrid,"Kiosk lock",kioskGood?"ok":"warn");
    const callsOk=d.settingsReceipt==="current" && d.dialerReady===true && d.phoneStateAccess!==false;
    const callsBad=d.settingsReceipt==="current" && (d.dialerReady===false || d.phoneStateAccess===false);
    addHealthBadge(healthGrid,"Calls",callsOk?"ok":callsBad?"warn":"muted");
    addHealthBadge(healthGrid,"Network",d.network==="matched"?"ok":(d.network==="setup"||d.network==="review")?"warn":"muted");

    if(d.settingsReceipt==="current"){
      const steps=[];
      const isThisPhone=isChildParentEmbedded && (device===embeddedDeviceId || inParentMode);
      if(d.network==="ordinary"){
        steps.push(isThisPhone
          ? "This phone is an ordinary install (not Device Owner), so Android cannot enforce durable kiosk lock or DNS/VPN protection. Tap This phone above for guided Durable Kiosk setup."
          : "This phone is an ordinary install (not Device Owner), so Android cannot enforce durable kiosk lock or DNS/VPN protection. Open familyphone.app/setup for the 1-click guided setup (no factory reset, no commands).");
      }else if(isThisPhone){
        if(d.phoneStateAccess===false || d.network==="setup")
          steps.push("Tap This phone at the top of the screen, then tap Enable full phone protection.");
      }else{
        if(!kioskGood && !inParentMode)
          steps.push("On the phone, tap Parent access to unlock Parent mode, tap Enable full phone protection if shown, then tap Return to kids mode.");
        else if(d.phoneStateAccess===false || d.network==="setup")
          steps.push("In Family Phone on the phone, tap Enable full phone protection.");
      }
      if(inParentMode)
        steps.push(isThisPhone
          ? "When finished, tap Kids Mode at the top right to lock this phone for your child."
          : "When finished on the phone, tap Return to kids mode to lock the home screen for your child.");
      if(steps.length){
        const box=append(card,"div","");
        box.className="nextStepsBox";
        append(box,"strong",isThisPhone?"Next steps on this phone":"Next steps on the phone");
        const list=append(box,"ol","");
        for(const step of steps)append(list,"li",step);
      }else if(kioskGood && callsOk && d.network==="matched"){
        append(card,"div","✓ Phone is locked and fully protected.").className="nextStepsReady";
      }
    }

    if(s.rules[d.child]?.breaks?.length && d.scheduleBreaks!==true)
      append(diag,"p","Weekly breaks unconfirmed. Update both Family Phone apps and sync before relying on breaks.").className="warning";
    if(s.rules[d.child]?.scheduleRequest?.enabled && d.scheduleExceptions!==true)
      append(diag,"p","Schedule requests unconfirmed. Update both Family Phone apps and sync.").className="warning";
    const dialer=d.settingsReceipt==="current"?d.dialerReady:null;
    const note=append(diag,"p",dialer===false?
      "Check calling before handoff. Review the default Phone app, outgoing call restrictions and kiosk access.":
      dialer===true?"Dialer checks passed. Verify calls on the phone.":
      "Dialer check pending — open Family Phone on this device and sync.");
    note.className=dialer===false?"warning":"mutedSmall";
  }
  if(Object.hasOwn(d,"phoneStateAccess")){
    const access=d.settingsReceipt==="current"?d.phoneStateAccess:null;
    if(access===false)
      append(diag,"p",isChildParentEmbedded
        ? "Incoming calls may be hidden in kiosk mode. Tap This phone above to allow Phone access in Family Phone and test a call."
        : "Incoming calls may be hidden in kiosk mode. In parent mode, allow Phone access for Family Phone and test a call.").className="warning";
    else append(diag,"small",access===true?"Phone permission granted. Test incoming calls before handoff.":"Incoming call permission unconfirmed. Update Family Phone and sync.");
  }
  if(d.timerAccess===false){
    const warning=append(diag,"p",isChildParentEmbedded
      ? "Alarms & reminders are off. Temporary apps and schedule exceptions need this permission. Automatic return to kids mode may be late. Tap This phone above to enable Alarms & reminders for Family Phone, then sync."
      : "Alarms & reminders are off. Temporary apps and schedule exceptions need this permission. Automatic return to kids mode may be late. In parent mode, enable Alarms & reminders for Family Phone, then sync.");
    warning.className="warning";
  }else if(d.timerAccess===null){
    append(diag,"p","Timer access unconfirmed. Sync Family Phone to check Alarms & reminders.").className="mutedSmall";
  }
  if(d.network){
    const notice=append(diag,"p",networkReport[d.network]);
    notice.className=(d.network==="review" || d.network==="setup")?"warning":"mutedSmall";
  }
  if(diag.children.length>1){
    if(diag.querySelector(".warning"))diag.open=true;
    card.append(diag);
  }
  if(d.studioStatus){
    const catalog=fullCatalog(s);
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
      const line=append(report,"p",[(catalog[pkg]||pkg),text,checks[code]].filter(Boolean).join(" · "));
      if(["controlOnly","controlMissing","removalOpen","notSuspended","unknown"].includes(code)){
        line.className="warning";
        report.open=true;
      }
      if(status==="requested"||status==="missing"){
        report.open=true;
        append(report,"p",isChildParentEmbedded
          ? "Tap This phone above → Advanced parent tools to open the Google Play listing and verify the publisher before installing."
          : "Open parent mode on the phone, select the Google Play listing and verify the publisher before installing. Sync to check installation.");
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
}

function familyControls(s,kids){
  phoneReports.clear();
  el("rules").hidden=true;
  const edit=s.available && s.role!=="viewer";
  const owner=edit && s.role==="owner";
  el("pending").replaceChildren();
  if(edit) for(const [request,item] of Object.entries(s.scheduleRequests||{}))scheduleReview(s,request,item);
  if(edit) for(const [request,item] of Object.entries(s.pendingRequests||{})){
    if(item.kind==="schedule" || item.state!=="pending")continue;
    const row=append(el("pending"),"article","");
    const phone=item.child+" · Phone "+item.device.slice(-6);
    const catalog=fullCatalog(s);
    const heading=item.kind==="time"?phone+" asks for extra time":
      item.kind==="app"?phone+" asks to open "+(catalog[item.package]||item.package):
      item.kind==="install"?phone+" asks to install "+(catalog[item.package]||item.package):
      item.kind==="quarantine"?phone+" downloaded "+(item.label||item.package)+" (quarantined)":
      phone+" request";
    append(row,"h2",heading);
    const detailParts=[];
    if(item.kind==="quarantine")detailParts.push("Hidden from child until approved");
    if(item.minutes)detailParts.push("Up to "+item.minutes+" min");
    if(item.kind!=="quarantine")detailParts.push("Expires "+new Date(item.until*1000).toLocaleTimeString());
    append(row,"p",detailParts.join(" · ")).className="muted";
    const btns=append(row,"div","");
    btns.className="btnRow";
    if(item.kind==="quarantine"){
      control(btns,"Approve",()=>send("quarantineDecision",{child:item.child,device:item.device,package:item.package,decision:"approve"}));
      control(btns,"Uninstall",()=>send("quarantineDecision",{child:item.child,device:item.device,package:item.package,decision:"uninstall"}),"danger");
    }else{
      const payload={request,child:item.child,device:item.device,kind:item.kind,until:item.until,revision:item.revision};
      control(btns,"Approve",()=>send("requestDecision",{...payload,approve:true,...(item.minutes?{minutes:item.minutes}:{})}));
      control(btns,"Decline",()=>send("requestDecision",{...payload,approve:false}),"quiet");
    }
  }
  if(edit) for(const [request,item] of Object.entries(s.unlocks||{}))accessRequest(request,item);
  if(edit) for(const [request,item] of Object.entries(s.unlockApprovals||{})){
    const row=append(el("pending"),"article","");
    const phone=item.child+" · Phone "+item.device.slice(-6);
    append(row,"h2",phone+" · Parent mode approved for "+item.minutes+" min");
    append(row,"p","Tap Check approval on the phone by "+new Date(item.until*1000).toLocaleTimeString()+".").className="muted";
    control(row,"Withdraw approval",()=>confirmAction("Withdraw approval for "+phone+"?",
      "Stops future checks. It cannot close a session or recall an approval already sent. Check the phone and return to kids mode if needed.",
      "Withdraw",()=>send("withdrawAccess",{request,...item})),"quiet smallBtn");
  }
  if(edit) for(const [request,c] of Object.entries(s.suggestions)){
    const row=append(el("pending"),"article","");
    append(row,"h2",c.child+" wants to add "+c.name);
    append(row,"p",displayNumber(c.number)+" "+c.address).className="muted";
    const groups=append(row,"details","");
    append(groups,"summary","Choose groups for "+c.child+" (optional)");
    append(groups,"p","Family approval shares this contact with all children. These groups apply only to "+c.child+".");
    const boxes=s.groups.map(name=>[name,checkBox(groups,name,false)]);
    const btns=append(row,"div","");
    btns.className="btnRow";
    for(const [choice,label] of [["child","Approve for "+c.child],["family","Approve for family"],["decline","Decline"]])
      control(btns,label,()=>send("review",{request,choice,
        groups:choice==="decline"?[]:boxes.filter(([,box])=>box.checked).map(([name])=>name)}),choice==="decline"?"quiet":"");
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
    append(box,"p","In Family Phone, save a recovery PIN, tap Unlock offline, then tap Scan pairing QR. Scan before the timer expires, then enter the 8-digit code shown on the phone.").className="muted";
    const timer=append(box,"p","");
    timer.className="pairTimer";
    const img=append(box,"img","");
    img.src=activePair.qr;
    img.alt="Pairing QR for Family Phone";
    const btns=append(box,"div","");
    btns.className="btnRow";
    const regen=append(btns,"button","Generate new QR");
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
    const cancel=append(btns,"button","Cancel pairing");
    cancel.type="button";
    cancel.className="quiet";
    cancel.onclick=()=>{activePair=null;clearPairTimer();render(state);};
  }
  if(s.action?.ok===false)append(el("people"),"p","Incorrect confirmation. Attempts left "+s.action.remaining).className="warning";

  for(const child of kids){
    const card=append(el("people"),"article","");
    card.className="childCard";
    const phones=Object.entries(s.phones).filter(([,d])=>d.child===child);

    // Header row
    const header=append(card,"div","");
    header.className="childHeader";
    const identity=append(header,"div","");
    identity.className="childIdentity";
    append(identity,"span",child.slice(0,1).toUpperCase()).className="childAvatar";
    const titleWrap=append(identity,"div","");
    const titleRow=append(titleWrap,"div","");
    titleRow.className="childTitleRow";
    append(titleRow,"h2",child);
    append(titleWrap,"div",s.children[child].profile+" · Bedtime "+formatClock(s.rules[child].end)).className="childMeta";

    const headerActions=append(header,"div","");
    headerActions.className="childHeaderActions";
    if(edit)control(headerActions,"Edit child",()=>editPerson("child:"+child),"quiet smallBtn");
    if(owner && s.enrollment)control(headerActions,"Pair phone",()=>send("pair",{child}),"smallBtn");
    if(owner){
      control(headerActions,"Delete child",()=>confirmAction("Delete "+child+"?",
        "This permanently removes their profile, family contact, private contacts and requests. "+
        "Other family contacts stay. Paired phones ("+phones.length+") will disconnect and keep their last saved settings. This does not wipe a phone.",
        "Delete permanently",()=>send("deleteChild",{child})),"danger smallBtn");
    }

    // 2-Column Workspace Grid
    const grid=append(card,"div","");
    grid.className="childGrid";

    // Left panel: Protection Health & Paired Phone(s)
    const healthPanel=append(grid,"div","");
    healthPanel.className="childHealthPanel";
    const healthHead=append(healthPanel,"div","");
    healthHead.className="panelSubhead";
    append(healthHead,"h3","Protection health");
    if(!phones.length){
      append(healthHead,"span","Not paired").className="pill mutedPill";
      append(healthPanel,"p","No phone paired").className="muted";
    }
    for(const [device,d] of phones){
      const region=append(healthPanel,"div","");
      phoneReports.set(device,{region,child,confirmed:d.confirmed});
      phoneReport(region,s,device,d);
      if(!owner) continue;
      if(!d.confirmed){
        const row=append(healthPanel,"div","");
        row.className="pairCodeRow";
        const code=append(append(row,"label","Code on phone"),"input","");
        code.inputMode="numeric";
        code.maxLength=12;
        code.placeholder="1234 5678";
        code.autocomplete="off";
        control(row,"Confirm phone",()=>send("confirm",{device,confirmation:code.value.replace(/[\s-]+/g,"")}));
      }
      const manageDet=append(healthPanel,"details","");
      manageDet.className="deviceManageDetails";
      append(manageDet,"summary","Manage phone");
      const actions=append(manageDet,"div","");
      actions.className="phoneActions";
      control(actions,"Disconnect",()=>confirmAction("Disconnect phone?","Locally saved settings will remain.","Disconnect",()=>send("revoke",{device})),"danger smallBtn");
    }

    // Right panel: Unified Policies & Visual 7-Day Weekly Schedule
    const policyPanel=append(grid,"div","");
    policyPanel.className="childPolicyPanel";
    renderWeeklyPolicies(policyPanel,s,child,edit);
    const policyHead=append(policyPanel,"div","");
    policyHead.className="panelSubhead";
    append(policyHead,"h3","Policy details & controls");
    const r=s.rules[child];
    const routineStrip=append(policyPanel,"div","");
    routineStrip.className="routineStrip";
    const hoursRow=append(routineStrip,"div","");
    hoursRow.className="routineRow";
    const hoursCopy=append(hoursRow,"div","");
    hoursCopy.className="routineCopy";
    append(hoursCopy,"span","Hours & bedtime").className="routineLabel";
    append(hoursCopy,"span","Weekdays "+formatClock(r.weekdayStart)+" – "+formatClock(r.end)+" · Weekends "+formatClock(r.weekendStart)+" – "+formatClock(r.end)).className="routineValue";
    if(edit)control(hoursRow,"Manage apps & hours",()=>editRules(child,r),"quiet smallBtn");
    const approvedNames=[...new Set(Object.entries(r.apps||{}).filter(([,m])=>m==="allow").map(([pkg])=>{
      const label=fullCatalog(s)[pkg]||pkg;
      return label.replace(/\s*\((Google|Samsung)\)$/,"").replace(/^(Google|Samsung)\s+/,"");
    }))];
    const appsRow=append(routineStrip,"div","");
    appsRow.className="routineRow";
    const appsCopy=append(appsRow,"div","");
    appsCopy.className="routineCopy";
    append(appsCopy,"span","Approved apps").className="routineLabel";
    append(appsCopy,"span",approvedNames.length?approvedNames.join(", "):"No apps approved yet").className="routineValue";
    if(edit)control(appsRow,"Edit apps",()=>editRules(child,r),"quiet smallBtn");
    if(r.dns){
      const dnsRow=append(routineStrip,"div","");
      dnsRow.className="routineRow";
      const dnsCopy=append(dnsRow,"div","");
      dnsCopy.className="routineCopy";
      append(dnsCopy,"span","Web & DNS safety").className="routineLabel";
      const dnsText=r.dns==="family.cloudflare-dns.com"?"Cloudflare Families · Malware & adult content blocked":
        r.dns==="security.cloudflare-dns.com"?"Cloudflare Security · Malware blocked":
        r.dns==="one.one.one.one"?"No DNS content filter":"Custom DNS · "+r.dns;
      append(dnsCopy,"span",dnsText+(r.vpn?" · VPN "+r.vpn:"")).className="routineValue";
    }
    assignmentCard(policyPanel,s,child,edit);
    const installedForChild=s.installedApps?.[child];
    if(installedForChild && Object.keys(installedForChild).length){
      const currentApps=r.apps||{};
      const entries=Object.entries(installedForChild).sort((a,b)=>{
        const score=p=>currentApps[p]==="allow"?2:currentApps[p]==="ask"?1:0;
        return score(b[0])-score(a[0]) || a[1].localeCompare(b[1]) || a[0].localeCompare(b[0]);
      });
      const approvedCount=entries.filter(([pkg])=>currentApps[pkg]==="allow").length;
      const box=append(policyPanel,"details","");
      box.open=true;
      box.className="installedAppsSection";
      append(box,"summary","Installed apps · "+approvedCount+" approved · "+entries.length+" installed");
      const wrap=append(box,"div","");
      wrap.className="installedAppsBody";
      let filterInput=null;
      if(entries.length>6){
        filterInput=append(wrap,"input","");
        filterInput.type="search";
        filterInput.placeholder="Filter installed apps…";
        filterInput.className="installedAppsFilter";
        filterInput.setAttribute("aria-label","Filter installed apps for "+child);
      }
      const list=append(wrap,"div","");
      list.className="installedAppsList";
      const drawInstalled=()=>{
        list.replaceChildren();
        const q=(filterInput?.value||"").trim().toLowerCase();
        const shown=entries.filter(([pkg,title])=>!q||(title+" "+pkg).toLowerCase().includes(q));
        if(!shown.length){
          append(list,"p","No installed apps match your filter.").className="mutedSmall";
          return;
        }
        for(const [pkg,title] of shown){
          const mode=currentApps[pkg]||"";
          const isAllowed=mode==="allow";
          const statusLabel=mode==="allow"?"Allowed":mode==="ask"?"Ask":mode==="block"?"Blocked":mode==="hide"?"Hidden":"Not allowed";
          const row=append(list,"div","");
          row.className="installedAppRow";
          const meta=append(row,"div","");
          meta.className="installedAppMeta";
          append(meta,"strong",title);
          append(meta,"span",pkg);
          const actions=append(row,"div","");
          actions.className="installedAppActions";
          const pill=append(actions,"span",statusLabel);
          pill.className="pill "+(isAllowed?"ok":mode==="block"?"warn":"mutedPill");
          if(edit && !BLOCKED_APP_STORES.has(pkg)){
            control(actions,isAllowed?"Remove":"Approve",()=>{
              const nextApps={...currentApps};
              if(isAllowed) delete nextApps[pkg];
              else nextApps[pkg]="allow";
              send("rules",{child,changes:{apps:nextApps}});
            },(isAllowed?"quiet":"")+" smallBtn");
          }
        }
      };
      if(filterInput) filterInput.oninput=drawInstalled;
      drawInstalled();
    }else{
      append(policyPanel,"p","Starter baseline active (Phone, Messages, Clock, Calculator, Contacts, Calendar, Camera, Gallery). Pair a phone to see and toggle all installed apps.").className="mutedSmall";
    }
    weeklyBreaks(policyPanel,s,child,edit);
    if(edit && s.rules[child].scheduleRequest) scheduleOptions(policyPanel,s,child);
    // Live "What <Child> sees" Phone Twin Preview matching actual Kids Mode Home.kt
    const childPhones=Object.entries(s.phones||{}).filter(([,p])=>p.child===child && p.confirmed);
    const qItems=childPhones.flatMap(([devId,p])=>Object.entries(p.quarantinedApps||{}).map(([pkg,label])=>({devId,pkg,label})));
    const isQ=(r.playStoreMode||"quarantine")==="quarantine";
    const twin=append(policyPanel,"div","");
    twin.className="phoneTwin";
    const tHead=append(twin,"div","");
    tHead.className="phoneTwinHead";
    append(tHead,"span","FAMILY PHONE · "+child.toUpperCase()).className="phoneTwinPill";
    const tBadge=append(tHead,"span",qItems.length?qItems.length+" waiting approval":"Bedtime "+formatClock(r.end));
    tBadge.className="phoneTwinBadge"+(qItems.length?" isQuarantine":"");
    const nowClock=new Date().toLocaleTimeString([],{hour:"numeric",minute:"2-digit",hour12:s.timeFormat!=="24h"});
    append(twin,"div",nowClock).className="phoneTwinClock";
    append(twin,"div","Phone").className="phoneTwinPhoneBtn";
    const installedMap=s.installedApps?.[child]||null;
    const allowedEntries=Object.entries(r.apps||{}).filter(([,m])=>m==="allow").map(([pkg])=>[
      pkg,
      installedMap?.[pkg]||s.catalog?.[pkg]||pkg.split(".").pop()||pkg
    ]).filter(([pkg])=>!installedMap||!Object.keys(installedMap).length||Object.prototype.hasOwnProperty.call(installedMap,pkg));
    if(isQ && !allowedEntries.some(([pkg])=>pkg==="com.android.vending")){
      allowedEntries.push(["com.android.vending","Google Play"]);
    }
    allowedEntries.sort((a,b)=>a[1].localeCompare(b[1]));
    append(twin,"div","Approved apps · "+allowedEntries.length).className="phoneTwinLabel";
    const tGrid=append(twin,"div","");
    tGrid.className="phoneTwinGrid";
    for(const [,name] of allowedEntries.slice(0,12)){
      const tile=append(tGrid,"div","");
      tile.className="phoneTwinTile";
      append(tile,"span",(name[0]||"A").toUpperCase()).className="phoneTwinGlyph";
      append(tile,"span",name);
    }
    if(qItems.length){
      const qWrap=append(twin,"div","");
      qWrap.className="phoneTwinQuarantine";
      append(qWrap,"strong","Quarantined downloads (hidden from "+child+")");
      for(const qi of qItems){
        const qRow=append(qWrap,"div","");
        qRow.className="quarantineItem";
        append(qRow,"span",qi.label||qi.pkg);
        const qb=append(qRow,"div","");
        qb.className="btnRow";
        control(qb,"Approve",()=>send("quarantineDecision",{child,device:qi.devId,package:qi.pkg,decision:"approve"}),"smallBtn");
        control(qb,"Uninstall",()=>send("quarantineDecision",{child,device:qi.devId,package:qi.pkg,decision:"uninstall"}),"danger smallBtn");
      }
    }
    // Play Store Access toggle (Auto-Quarantine default vs Blocked)
    if(edit){
      const psRow=append(policyPanel,"div","");
      psRow.className="playStoreRow";
      const psCopy=append(psRow,"div","");
      psCopy.className="routineCopy";
      append(psCopy,"span","Google Play Store").className="routineLabel";
      append(psCopy,"span",isQ?"Allowed with Auto-Quarantine (new downloads pause until approved)":"Blocked in Kids Mode").className="routineValue";
      control(psRow,isQ?"Block Play Store":"Allow + Auto-Quarantine",()=>{
        send("rules",{child,changes:{playStoreMode:isQ?"blocked":"quarantine"}});
      },"quiet smallBtn");
    }
    const policyActions=append(policyPanel,"div","");
    policyActions.className="btnRow";
    if(edit)control(policyActions,"Network protection",()=>editNetwork(child),"quiet smallBtn");
    if(edit){
      const advanced=append(policyPanel,"details","");
      append(advanced,"summary","Advanced");
      append(advanced,"p","Original app rules apply where no policy replaces them.");
      control(advanced,"Edit rules",()=>editRules(child,s.rules[child]),"quiet smallBtn");
      parentTimers(advanced,child,s);
    }
  }
  // Security & Audit Log across paired phones
  const auditEntries=(s.auditLog||[]).slice().reverse();
  if(auditEntries.length){
    const auditCard=append(el("people"),"details","");
    auditCard.className="panelCard";
    append(auditCard,"summary","Security & unlock audit log · "+auditEntries.length+" event(s)");
    const list=append(auditCard,"div","");
    list.className="auditList";
    const labels={
      offline_unlock_success:"Offline PIN unlock used",
      offline_unlock_failed:"Failed offline PIN attempt",
      online_unlock_approved:"Parent mode approved online",
      kiosk_released:"Kiosk lock released",
      kiosk_interrupted:"Kiosk lock interrupted",
      device_owner_removed:"Device Owner removed",
      network_restored:"Managed network settings restored",
      subscription_released:"Kiosk auto-released (plan ended)",
      parent_mode_ended:"Returned to Kids Mode",
      app_quarantined:"New Play Store download quarantined",
      quarantine_approved:"Quarantined app approved",
      quarantine_uninstall:"Quarantined app uninstall requested"
    };
    const highEvents=new Set(["offline_unlock_success","offline_unlock_failed","kiosk_released","kiosk_interrupted","device_owner_removed"]);
    for(const ev of auditEntries.slice(0,30)){
      const row=append(list,"div","");
      row.className="auditRow"+(highEvents.has(ev.event)?" auditHigh":"");
      const left=append(row,"div","");
      append(left,"strong",(labels[ev.event]||ev.event)+" · "+(ev.child||""));
      if(ev.detail) append(left,"div",ev.detail).className="mutedSmall";
      const right=append(row,"div","");
      right.className="auditMeta";
      const loc=(ev.lat!==undefined && ev.lon!==undefined)?" · approx "+ev.lat+", "+ev.lon:"";
      right.textContent=new Date(ev.at*1000).toLocaleString()+" · "+(ev.device||"").slice(-6)+loc;
    }
  }
}

el("link").onclick=()=>send("link");
el("unlink").onclick=()=>send("unlink");

el("erase").onclick=()=>confirmAction("Delete this household?","This permanently removes access for all parents.","Delete permanently",()=>{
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

function weeklyBreaks(card,s,child,edit){
  const saved=s.rules[child].breaks||[];
  if(!edit && !saved.length)return;
  const days=["Mon","Tue","Wed","Thu","Fri","Sat","Sun"];
  const area=append(card,"details","");
  append(area,"summary","Weekly app breaks · "+(saved.length||"Off"));
  append(area,"p","Pause apps children can open, including required apps, in the phone’s local time. Calls and hidden background apps stay available. On ordinary installs, only launcher shortcuts pause. Add up to 14 breaks. Remove all and save to turn breaks off.");
  if(!edit){
    for(const item of saved)append(area,"p",item.days.map(day=>days[day-1]).join(", ")+" · "+formatClock(item.start)+"–"+formatClock(item.end));
    return;
  }
  const form=append(area,"form","");
  form.className="breakEditor";
  const list=append(form,"div","");
  const error=append(form,"p","");
  error.setAttribute("role","alert");
  const btns=append(form,"div","");
  btns.className="btnRow";
  const add=append(btns,"button","Add break");
  add.type="button";
  add.className="quiet smallBtn";
  const saveBtn=append(btns,"button","Save breaks");
  saveBtn.className="smallBtn";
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
    },"quiet smallBtn");
    update();
    return entry;
  }
  saved.forEach(row);
  add.onclick=()=>{
    dirty=true;
    row({days:[1,2,3,4,5],start:"17:00",end:"18:00"}).checks[0].focus();
  };
  control(btns,"Discard changes",()=>{
    list.replaceChildren();
    rows.length=0;
    saved.forEach(row);
    update();
    area.open=false;
    area.querySelector("summary").focus();
  },"quiet smallBtn");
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
  append(form,"button","Save request settings").className="smallBtn";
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
    append(row,"p","Approved for "+item.minutes+" min, ending by "+until+". The phone must sync before the pause ends.").className="muted";
    return;
  }
  append(row,"p","Reply by "+until+". The timer starts on approval and stops when this pause ends. Other restrictions still apply.").className="muted";
  const minutes=append(append(row,"label","Minutes to allow (up to "+item.minutes+")"),"input","");
  Object.assign(minutes,{type:"number",min:1,max:item.minutes,step:1,required:true,value:Math.min(15,item.minutes)});
  const decide=(approve,duration)=>send("scheduleDecision",{request,child:item.child,device:item.device,
    revision:item.revision,scope:item.scope,until:item.until,approve,minutes:duration});
  const btns=append(row,"div","");
  btns.className="btnRow";
  control(btns,"Approve exception",()=>{
    if(!minutes.reportValidity())return;
    const duration=minutes.valueAsNumber;
    confirmAction("Allow "+duration+" min for "+item.child+"?",phone+" · "+interval+". Only this pause can be lifted. Parent mode stays locked.",
      "Allow once",()=>decide(true,duration));
  });
  control(btns,"Decline exception",()=>decide(false,item.minutes),"quiet");
}
