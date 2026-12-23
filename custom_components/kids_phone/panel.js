class KidsPanel extends HTMLElement {
  // Retain compatibility with saved policies while screen time is on the roadmap.
  get screenTime(){return false}
  generation=0;
  set hass(h) {
    const changed=this.h && (this.h.user?.id!==h.user?.id || this.h.connection!==h.connection);
    if(changed){this.advanced=false;this.contactsOpen=false;this.directoryChild=null;this.directoryPage=null;this.bookPage=null}
    this.h=h;
    if(h.connected===false && this.root?.querySelector("main")){
      this.lock();
    }else if(!this.root || changed){
      this.root??=this.attachShadow({mode:"open"});
      this.refresh();
    }
  }
  connectedCallback(){
    if(this.root&&!this.root.querySelector("main"))this.refresh();
    this.resume=()=>{
      if(document.hidden)return this.hideDashboard();
      if(this.resumeContacts){
        this.resumeContacts=false;
        if(this.h?.connected!==false)return this.refresh();
      }
      if(!this.stamp)return;
      if(Date.now()-this.checked>10000)this.lock();
      else this.checkAccess();
    };
    document.addEventListener("visibilitychange",this.resume);
    window.addEventListener("pageshow",this.resume);
    this.offline=()=>this.lock();
    window.addEventListener("offline",this.offline);
    window.addEventListener("pagehide",this.offline);
  }
  hideDashboard(){
    this.resumeContacts=Boolean(this.contactStamp);
    this.lock("Dashboard hidden. Refresh to verify access again.");
  }
  disconnectedCallback(){
    this.invalidate();
    this.root?.replaceChildren();
    document.removeEventListener("visibilitychange",this.resume);
    window.removeEventListener("pageshow",this.resume);
    window.removeEventListener("offline",this.offline);
    window.removeEventListener("pagehide",this.offline);
  }
  invalidate(){
    this.generation++;
    clearTimeout(this.timer);
    clearTimeout(this.deadline);
    this.stamp=null;
    this.reportStamp=null;
    this.phoneStamp=null;
    this.updatePhones=null;
    this.updateParentRequests=null;
    this.contactStamp=null;
    this.updateRequests=null;
    this.updateContactReports=null;
    this.checking=false;
  }
  lock(message="Access could not be verified. Reconnect to Home Assistant and refresh."){
    this.invalidate();
    const main=this.root?.querySelector("main");
    if(!main)return;
    const alert=main.querySelector("#error");
    alert.textContent=message;
    alert.dataset.denied="true";
    const retry=document.createElement("button");
    retry.textContent="Refresh status";
    retry.onclick=()=>this.refresh();
    main.replaceChildren(main.querySelector("h1"),alert,retry);
    this.root.querySelector("button.reload")?.remove();
  }
  watch(){
    this.checked=Date.now();
    this.timer=setTimeout(()=>this.checkAccess(),this.contactStamp?2000:5000);
  }
  async checkAccess(){
    if(!this.stamp || this.checking)return;
    this.checking=true;
    const generation=this.generation;
    clearTimeout(this.timer);
    this.deadline=setTimeout(()=>{if(generation===this.generation)this.lock()},5000);
    try{
      const args=this.reportStamp?{reports:true}:{};
      if(this.phoneStamp)args.phoneStamp=this.phoneStamp;
      if(this.contactStamp)args.contactStamp=this.contactStamp;
      const result=await this.call("access",args);
      if(generation!==this.generation)return;
      clearTimeout(this.deadline);
      this.checking=false;
      if(result?.accessStamp!==this.stamp){
        this.lock("Access changed. Refresh to load the current permissions.");
        return;
      }
      if(this.phoneStamp && this.phoneStamp!==result.reportStamp){
        if(!result.phoneReports || !result.reportStamp)return this.lock();
        this.updatePhones(result.phoneReports,result.revision);
        this.phoneStamp=result.reportStamp;
      }
      if(result.parentRequests)this.updateParentRequests?.(result.parentRequests);
      if(Array.isArray(result.contactReports))
        this.updateContactReports?.(result.contactReports,result.revision);
      if(result.contactStamp && result.suggestions && this.updateRequests){
        this.contactStamp=result.contactStamp;
        this.updateRequests(result.suggestions,result.revision);
        if(generation!==this.generation)return;
      }
      if(this.reportStamp && result.reportStamp!==this.reportStamp){
        for(const notice of this.root.querySelectorAll(".report-change"))notice.hidden=false;
      }
      this.watch();
    }catch{
      if(generation===this.generation)this.lock();
    }
  }
  async call(op,args={}) {
    const generation=this.generation;
    try{
      const result=await this.h.callWS({type:"kids_phone/manage",op,args});
      if(generation!==this.generation)throw Error();
      return result;
    }catch(error){
      if(generation===this.generation && error?.code==="storage_error")
        this.lock("Home Assistant could not verify household storage. Changes may have been saved. Refresh status and check the result before trying again.");
      if(generation===this.generation && error?.code==="access_denied")
        this.lock("Access denied. Check your Kids Phone permissions with a parent, then refresh.");
      throw error;
    }
  }
  async refresh(){
    const screenTime=this.screenTime;
    const deferred=key=>!screenTime && ["weekday","weekend","individual","appMinutes","bonus","warnings","time"].includes(key);
    this.invalidate();
    const generation=this.generation;
    const call=(op,args)=>{
      if(generation!==this.generation)throw Error();
      return this.call(op,args);
    };
    const root=this.root;
    root.innerHTML=`<style>
    :host{display:block;background:var(--primary-background-color);color:var(--primary-text-color);height:100%;overflow:auto}
    main{max-width:880px;margin:auto;padding:24px;font:16px/1.5 system-ui}
    h1{letter-spacing:-1px;margin-bottom:4px}h2{margin:24px 0 8px;font-size:19px}
    section{padding:16px 20px;border-radius:16px;background:var(--card-background-color);margin:12px 0;border:1px solid var(--divider-color)}
    button,input,select,textarea{margin:5px 5px 5px 0;border:1px solid var(--divider-color);border-radius:9px;font:inherit;color:inherit;background:transparent;padding:9px;max-width:100%;box-sizing:border-box}
    button{cursor:pointer;background:#135952;color:white;padding:10px 16px}label{display:block}textarea{width:100%;font:14px monospace}
    #error{color:var(--error-color)}img{max-width:100%}small{display:block}
    main{overflow-wrap:anywhere}h1{font-size:30px}summary{cursor:pointer;font-weight:600;padding:12px 0}
    strong{display:block;font-size:18px;margin-bottom:10px}
    small{color:var(--secondary-text-color);margin:6px 0 12px;line-height:1.5}
    button:disabled{opacity:.6;cursor:wait}
    input:not([type=checkbox]),select{display:block;width:100%;min-height:44px;background:var(--card-background-color)}
    label{font-size:15px;font-weight:500}button{min-height:44px}
    :focus-visible{outline:3px solid var(--primary-color);outline-offset:3px}
    .grid{display:grid;grid-template-columns:repeat(auto-fit,minmax(min(220px,100%),1fr));gap:12px}
    fieldset{min-width:0;margin:12px 0;border:1px solid var(--divider-color);border-radius:10px}
    .days{display:flex;flex-wrap:wrap;gap:4px}
    .days label{display:flex;align-items:center;gap:4px;padding:0 8px;min-height:44px;cursor:pointer}
    .days input{width:18px;height:18px;margin:0}
    @media(max-width:540px){main{padding:14px}section{padding:16px}button{width:100%}}
    :host{background:#f7f7f8;color:#17181b;--card-background-color:#fff;--divider-color:#d5d8df;--primary-color:#002fa7;--secondary-text-color:#535862;--error-color:#9e1733;color-scheme:light}
    main{max-width:960px;padding:28px 32px 72px;font:16px/1.5 "Helvetica Neue",Helvetica,Arial,sans-serif}
    main,h1,h2,h3,section,div,article,aside{box-sizing:border-box;min-width:0}
    h1{font-size:25px;letter-spacing:-1px;margin:0;line-height:1.35}
    main>small:first-of-type{font-size:13px;margin:4px 0 18px}
    section{border-radius:8px;padding:22px}
    button,input,select,textarea,fieldset{border-radius:6px}
    button{background:#002fa7;border:1px solid transparent;font-weight:600;font-size:15px}
    button:hover{background:#002174}
    button.quiet{background:white;color:#002fa7;border-color:#cbd1df}
    button.quiet:hover{background:#edf1ff}
    main:not(.simple) .guided,main.simple .expert,[hidden]{display:none!important}
    .bar{display:flex;flex-wrap:wrap;align-items:center;gap:8px;border-top:1px solid #cdd1d9;padding:14px 0}
    .bar button{margin:0}
    .bar button:last-child{margin-left:auto}
    .route{display:grid;grid-template-columns:repeat(4,minmax(0,1fr));gap:6px;list-style:none;padding:0;margin:6px 0 26px}
    .route li{border-top:3px solid #d5d8df;color:#616774;font-size:14px;padding:8px 0}
    .route li[aria-current],.route .done{border-color:#002fa7;color:#002fa7}
    .route li[aria-current]{font-weight:700}
    .route b{font-size:13px;font-variant-numeric:tabular-nums;margin-right:8px}
    .intro{display:grid;grid-template-columns:1fr 150px;gap:18px;align-items:center;margin:12px 0 24px}
    .intro h2{font-size:clamp(32px,4vw,48px);letter-spacing:-.045em;line-height:1.06;margin:0}
    .intro p{margin:12px 0 0;max-width:54ch;color:#474e59}
    .intro svg{width:100%;max-height:126px}
    .family{display:grid;grid-template-columns:repeat(auto-fit,minmax(min(295px,100%),1fr));gap:14px}
    .member,.task{background:#fff;padding:22px;border:1px solid #d5d8df;border-radius:8px}
    .member h3{font-size:23px;letter-spacing:-.6px;margin:0}
    .member p{margin:12px 0;border-top:1px solid #e1e4ec;padding-top:12px}
    .member small{font-size:14px}
    .member button,.task button{margin-top:12px}
    .task{margin-bottom:16px}
    .task h3{margin:0 0 10px;font-size:20px}
    .task label{margin:12px 0}
    .task img{display:block;width:min(100%,285px);image-rendering:pixelated;margin:12px 0}
    .task [role=alert]:not(:empty){color:var(--error-color)}
    .guided:focus,.bar:focus{outline:none}
    .task ol{padding-left:22px}
    .task li{margin:6px 0}
    .tools{display:flex;flex-wrap:wrap;gap:6px;margin:16px 0}
    .directory .contactRow{display:grid;grid-template-columns:minmax(0,1fr) auto;align-items:center;column-gap:16px;padding:16px 0;border-bottom:1px solid var(--divider-color);overflow-wrap:anywhere}
    .directory .contactRow>*{grid-column:1;margin:2px 0}
    .directory .contactRow>button:first-of-type{grid-column:2;grid-row:1/4}
    .directory .contactRow>.tools{grid-column:1/-1}
    .directory .contactRow>button:nth-of-type(2){grid-column:2}
    .directory .contactRow strong{font-size:16px}
    .directory .contactRow button,.directory .tools button{background:white;color:var(--primary-color);border-color:#cbd1df}
    .directory .contactRow button:hover,.directory .tools button:hover{background:#edf1ff}
    .directory .tools button:first-child{background:var(--primary-color);color:white}
    .directory .preview{background:#edf4ff;border-radius:12px;padding:14px;margin:16px 0}
    .directory .preview p{grid-column:1/-1;margin:0}
    .directory .preview label{margin:0}
    .directory .days label{border:1px solid #cbd1df;border-radius:10px}
    .directory .days label:has(:checked){background:#e4f6f2;color:#0a5c53;border-color:#0a7066}
    main.simple .guided .directory.expert{display:block!important}
    @media(max-width:480px){.directory .contactRow{display:block}.directory .contactRow>button{margin-top:6px}}
    .contactRow p{margin:4px 0}
    .tools button{margin:0}
    .jump{position:sticky;top:0;z-index:1;background:#f7f7f8;padding:8px 0;display:flex;gap:8px}
    .jump select{flex:1;min-width:0}
    .jump button{flex-shrink:0}
    main.simple #saved{font-size:14px}
    @media(max-width:560px){
      main{padding:18px 14px 48px}.intro{grid-template-columns:1fr;gap:0;margin:6px 0 20px}
      .intro svg{display:none}.bar button,.jump button{font-size:14px;padding:9px;width:auto}
      .route b{display:block}.route li{font-size:13px}.task,.member,section{padding:16px}
      .bar{gap:4px}.jump select{font-size:14px}
    }
    :host{--primary-color:#08695e;--secondary-text-color:#526777;--divider-color:#dbe5eb;--mint:#e0f4ed;--ink:#183345;color:var(--ink);background:#f1f5f8}
    main{max-width:1020px;font:15px/1.45 system-ui,sans-serif;padding-top:18px}
    h1{margin:0;font-size:25px}main>small:first-of-type{margin-bottom:8px}
    .bar{border:0;gap:6px;padding:6px 0 12px}.bar button{font-size:13px;padding:8px 10px}
    .primaryNav{display:flex;gap:5px;flex-wrap:wrap;margin-right:auto}
    .primaryNav svg{width:19px;height:19px;stroke:currentColor;fill:none;stroke-linecap:round;stroke-linejoin:round;stroke-width:1.8}
    .primaryNav button{display:inline-flex;gap:7px;align-items:center;font-size:16px;padding:10px 15px;background:transparent;color:var(--ink)}
    .primaryNav button[aria-pressed=true]{background:var(--primary-color);color:white}
    .bar button:last-child{margin-left:0}
    button,input,select,.task,.member,section{border-radius:11px}
    .member,.task{border-color:var(--divider-color);border-radius:17px}
    .intro h2{font-size:30px}.intro p{margin-top:5px}.intro svg{max-height:86px}
    button{background:var(--primary-color)}button:hover{background:#05554b}
    button.quiet,.bar button.quiet{background:white;color:var(--primary-color);border-color:#ccdce2}
    button.quiet:hover,.primaryNav button[aria-pressed=false]:hover,button.chip:hover{background:#edf9f6}
    .directory{container-type:inline-size;max-width:100%;font-size:15px}
    .guided .directory{margin:0;background:none;border:0;padding:0}
    .guided .directory>strong,.guided .directory>details,.directory.policyView>details,.childSelect{display:none}
    .directoryTitle,.headingRow,.ruleTitle,.person,.groupRow,.rowActions,.bookTabs,.switcher{display:flex;gap:10px;align-items:center;flex-wrap:wrap}
    .directoryTitle,.groupRow{justify-content:space-between}
    .directory h2,.directory h3,.directory h4,.directory strong,.directory button{margin:0}
    .directory h2{font-size:27px;letter-spacing:-1px}
    .directory h3{font-size:19px;letter-spacing:-.5px}
    .directory h4{font-size:13px;color:var(--secondary-text-color);margin:18px 0 8px}
    .directory p,.directory small{margin:5px 0;color:var(--secondary-text-color)}
    .directory [role=alert]{color:var(--error-color)}
    .addressMatches:not(:empty){border:1px solid var(--divider-color);border-radius:12px;padding:6px;max-height:280px;overflow:auto}
    .addressMatches button.quiet{display:block;text-align:left;width:100%;white-space:normal;padding:10px 12px}
    .addressMatches button:focus-visible{outline:2px solid var(--accent-color);outline-offset:-3px}
    .directory input,.directory select{font-size:16px;font-weight:400;margin-right:0}
    .directory label{font-size:14px;font-weight:600;margin:8px 0}
    .directory button,.directory .tools button{font-size:14px;min-height:44px}
    .directory button.add:before{content:"＋ ";font-size:16px}
    .switcher,.bookTabs{gap:6px;margin:12px 0}
    .switcher button,.bookTabs button{display:flex;align-items:center;gap:8px;border:1px solid transparent;color:var(--secondary-text-color);background:transparent;padding:8px 12px}
    .switcher button{background:white;border-color:var(--divider-color);color:var(--ink);padding:6px 12px 6px 7px}
    .switcher button[aria-pressed=true],.bookTabs button[aria-pressed=true]{color:#07584c;background:var(--mint);border-color:#77b8aa}
    .avatar,.rank{border-radius:50%;width:42px;height:42px;display:grid;place-items:center;font-weight:700;flex:none}
    .switcher .avatar,.rank{width:29px;height:29px;font-size:13px}
    .tone0{background:#d9e9fa;color:#285780}.tone1{background:#ecdefb;color:#684099}
    .tone2{background:#ffe2d6;color:#973f2d}.tone3{background:#d3f0e8;color:#205d52}
    .primaryNav:not(:empty)~button{font-weight:500}
    .guided .bookTabs button.policyLink{display:none}
    button.reload{display:block;margin:0 auto 20px;font-size:13px}
    .directory .rowActions button.quiet{color:#943848}
    .directory .fields{margin-top:10px}
    .directory .empty{border-radius:14px;background:#f6fafc;padding:28px 14px}
    .directory .sheet>small{max-width:72ch}
    .sheet,.ruleCard,.directions>div{background:white;border:1px solid var(--divider-color);border-radius:17px;padding:20px;margin:12px 0}
    .sheet>button,.sheet>div:not(.tools,.person,.groupRow)>button{margin:6px 6px 0 0}
    .person,.groupRow{padding:14px 0;border-bottom:1px solid var(--divider-color)}
    .person:last-child,.groupRow:last-child{border:0}
    .person>div:first-of-type,.groupRow>div,.ruleTitle>div{flex:1 1 110px}
    .person strong,.groupRow strong,.ruleTitle strong{font-size:16px}
    .person small,.ruleTitle small{margin:1px 0}
    .count,.badge{display:inline-block;background:var(--mint);color:#096657;padding:4px 9px;font-size:12px;font-weight:600;border-radius:24px;margin:3px 4px 0 0}
    .count,.attention{background:#fff3db;color:#844704}
    .empty{padding:20px 0;text-align:center}.empty p{margin:7px auto 15px}
    .directory .preview,.directions small{background:var(--mint);color:#07584c;padding:14px;border-radius:12px}
    .preview .full{grid-column:1/-1}.preview h4.full{margin:0;color:inherit}
    .result{display:grid;grid-template-columns:1fr 1fr;gap:8px;font-size:14px}
    .result strong{grid-column:1/-1;font-size:17px}
    .result b,.ruleCard b{font-size:12px;color:var(--secondary-text-color)}
    .ruleCard{padding:15px;border-radius:13px}.ruleCard.winning{border-color:#69ad9e}
    .ruleCard.winning .rank{background:var(--primary-color);color:white}
    .rank{background:#edf3f7}.ruleCard .grid{margin:8px 0 0 39px;font-size:14px}
    .ruleCard .tools{margin:8px 0 0 39px}.ruleCard .tools:empty{display:none}
    .directory .ruleCard .tools button{padding:6px 10px;background:white;color:var(--primary-color);border-color:var(--divider-color)}
    .directions>div{padding:12px}.times{grid-template-columns:repeat(auto-fit,minmax(min(150px,100%),1fr));align-items:center}
    .directory .days label{margin:3px 0}
    @media(max-width:830px){.primaryNav{flex-basis:100%;margin-bottom:4px}.primaryNav button{flex:1;justify-content:center;padding:8px;font-size:14px}.bar button.quiet{font-size:12px}}
    @media(max-width:540px){.primaryNav{flex-wrap:nowrap}.primaryNav button{flex-direction:column;gap:3px;font-size:13px}.directory button{width:auto}.bar{padding:4px 0}.bar button.quiet{padding:5px 7px}}
    @container(max-width:530px){
      .sheet{padding:13px}.switcher button{flex:1 1 42%}.bookTabs{gap:3px}.bookTabs button{padding:6px;font-size:13px}
      .directoryTitle h2{font-size:22px}.directoryTitle button{padding:8px}.person .rowActions{flex-basis:100%}
      .person>.avatar{width:32px;height:32px;font-size:12px}.person button,.ruleTitle button{padding:7px}
      .ruleCard .grid,.ruleCard .tools{margin-left:0}.ruleCard .grid{gap:4px}.result{grid-template-columns:1fr}
    }
    .studio dialog{width:min(580px,94vw);max-height:84vh;max-width:94vw;padding:22px;box-sizing:border-box;border:none;border-radius:14px;color:inherit;overflow-wrap:anywhere}
    .studio dialog::backdrop{background:#0e1e38a1}
    .studio h2,.studio h3{margin:0 0 12px}
    .studio .listing{display:flex;align-items:center;flex-wrap:wrap;padding:10px 0;border-top:1px solid var(--divider-color)}
    .studio .listing div:first-child{flex:1 1 180px}
    .studio .toggle{display:flex;align-items:center;gap:8px;min-height:44px}
    .studio .toggle input{order:-1;width:20px;height:20px}
    .studio aside{background:#edf4ff;padding:14px;margin:14px 0;border-radius:10px}
    .studio .warning,.studio [role=alert]{color:var(--error-color)}
    .studio .tools button{width:auto;flex:1 0 auto;max-width:100%}
    .primaryNav:has([data-page=studio]){flex-wrap:wrap}
    </style>
    <main><h1>Kids Phone</h1><small>Development preview · Keep the phone with a parent during testing</small><p id="error" role="alert"></p></main>`;
    const el=(parent,tag,text)=>{const node=document.createElement(tag);if(text!==undefined)node.textContent=text;parent.append(node);return node};
    const main=root.querySelector("main");
    const reload=el(root,"button","Reload dashboard");
    reload.className="quiet reload";
    reload.onclick=()=>{
      if(confirm("Reload Kids Phone from Home Assistant? Unsaved edits will be lost."))window.location.reload();
    };
    const err=()=>{
      if(generation!==this.generation)return;
      const alert=root.querySelector("#error");
      if(!alert.dataset.denied)alert.textContent="Changes could not be confirmed. Refresh before retrying and check your permissions and settings.";
    };
    const btn=(parent,text,onclick)=>{const b=el(parent,"button",text);b.onclick=async()=>{b.disabled=true;try{await onclick()}catch{err()}finally{b.disabled=false}}};
    const field=(parent,title,value="",type="text")=>{const l=el(parent,"label",title+" ");const n=el(l,"input");n.type=type;n.value=value;return n};
    const select=(parent,title,items,value)=>{
      const label=el(parent,"label",title+" ");
      const input=el(label,"select");
      for(const [key,text] of Object.entries(items))el(input,"option",text).value=key;
      input.value=value;
      return input;
    };
    const validPackage=pkg=>typeof pkg==="string" && pkg.length<=255 && !pkg.startsWith("org.kidsphone.") &&
      /^[A-Za-z][a-zA-Z0-9_]*(\.[A-Za-z][a-zA-Z0-9_]*)+$/.test(pkg);
    const textingModes={approved:"Send and receive",receive:"Receive only",off:"Off"};
    const musicPackage="com.apple.android.music";
    const appModes={allow:"Allow",ask:"Ask a parent",install:"Request installation",hide:"Hide",block:"Block requested"};
    const musicNotice="Kids Phone cannot filter explicit songs or verify Apple Music content settings.";
    const appEditor=(parent,configured={},getProfile)=>{
      const inherit=!!getProfile;
      const area=el(parent,"details");
      el(area,"summary",inherit?"App overrides":"Apps in kids mode");
      el(area,"small","In the Device Owner test kiosk, Block suspends eligible installed, launchable non-system apps during kids mode. Hide removes the shortcut and managed allowlist entry only. After choosing Allow or Ask a parent, prepare the kiosk again on the phone.");
      el(area,"small","Ask a parent lets a child request temporary access to this installed app when app requests are enabled. Hide and Block do not offer requests.");
      el(area,"small","Google Play, other app stores, browsers, Settings, Gmail and Home Assistant Companion are reserved for parents. Choosing Allow does not grant kids access to these apps.");
      el(area,"small","Ordinary installations control shortcuts only. A parent can open Google Play from the agent for eligible configured apps set to Allow, Ask a parent, Request installation or Hide.");
      el(area,"small","Request installation lists eligible missing packages when requests are enabled. Only the first 40 configured packages in alphabetical order can be checked. The app stays hidden after installation. Google Play and local APK approval for this rule require a current installation handoff.");
      const music=select(area,"Apple Music access",{"":inherit?"Follow profile":"No rule",...appModes},configured[musicPackage]||"");
      const effectiveMusic=el(area,"small");
      el(area,"small",musicNotice+" Check playback and content restrictions inside Apple Music on each phone before allowing access. Choose Block if you cannot verify the settings.");
      if(screenTime)el(area,"small","Use the daily app limits below to cap foreground time. Music may keep playing in the background.");
      const list=el(area,"div");
      const rules=new Map();
      const inherited=()=>getProfile?.()?.apps||{};
      const add=(pkg,mode)=>{
        if(!validPackage(pkg) || rules.has(pkg) || pkg===musicPackage)throw Error();
        const row=el(list,"div");
        const choice=select(row,pkg,inherit?{"":"Follow profile",...appModes}:appModes,mode);
        const hint=el(row,"small");
        rules.set(pkg,{row,choice,hint});
        btn(row,inherit?"Use profile":"Remove rule",()=>{
          choice.value="";
          if(!Object.hasOwn(inherited(),pkg)){
            row.remove();
            rules.delete(pkg);
          }
          update();
        });
        return choice;
      };
      const update=()=>{
        const base=inherited();
        const mode=music.value||base[musicPackage];
        effectiveMusic.textContent=(inherit&&!music.value?"From profile":"Selected")+" · "+
          (appModes[mode]||"No rule")+" · "+musicPackage;
        for(const pkg of Object.keys(base)){
          if(pkg!==musicPackage && !rules.has(pkg))add(pkg,"");
        }
        for(const [pkg,{row,choice,hint}] of rules){
          if(!inherit)continue;
          if(!choice.value && !Object.hasOwn(base,pkg)){
            row.remove();rules.delete(pkg);
          }else hint.textContent="Profile · "+(appModes[base[pkg]]||"No rule");
        }
      };
      for(const [pkg,mode] of Object.entries(configured))if(pkg!==musicPackage)add(pkg,mode);
      music.onchange=update;
      update();
      const input=field(area,"Android package name");
      const error=el(area,"p");
      error.setAttribute("role","alert");
      const fail=(message,control)=>{
        area.open=true;
        error.textContent=message;
        control.focus();
        return false;
      };
      btn(area,"Add app",()=>{
        const pkg=input.value.trim();
        if(!validPackage(pkg))return fail("Enter a valid Android app package.",input);
        if(pkg===musicPackage)return fail("Use Apple Music access above.",music);
        if(rules.has(pkg))return fail("Use the existing rule for this app.",rules.get(pkg).choice);
        error.textContent="";
        input.value="";
        const choice=add(pkg,"hide");
        update();
        choice.focus();
      });
      const read=()=>{
        error.textContent="";
        const result={};
        if(music.value)result[musicPackage]=music.value;
        for(const [pkg,{choice}] of rules)if(choice.value)result[pkg]=choice.value;
        if(Object.keys({...inherited(),...result}).length>200)
          return fail("Use at most 200 app rules including inherited packages.",input);
        return result;
      };
      return {read,update};
    };
    const limitEditor=(parent,configured={},getProfile,childDefault)=>{
      const area=el(parent,"details");
      el(area,"summary",getProfile?"Daily app limit overrides":"Daily app limits");
      el(area,"small","Set a daily foreground limit for one optional Android app. Calling stays available. Ordinary installs check only when opening a shortcut. This replaces the default per-app minutes. The shared daily budget and schedule still apply. Extra time cannot raise this limit.");
      el(area,"small","Use 0 for shared time only. Limits do not grant access. They apply when an app is allowed or temporarily approved.");
      if(getProfile)el(area,"small","Leave minutes blank to follow the selected profile. Each package inherits independently.");
      const list=el(area,"div"),rows=new Map();
      const name=field(area,"Package for daily limit");
      name.placeholder="org.example.reader";
      const error=el(area,"p");
      error.setAttribute("role","alert");
      const fail=(message,input)=>{
        area.open=true;
        error.textContent=message;
        input.focus();
        return false;
      };
      const add=(pkg,value)=>{
        const row=el(list,"div");
        const input=field(row,"Daily minutes · "+pkg,value,"number");
        input.min=0;input.max=1440;input.step=1;
        input.required=!getProfile;
        const hint=el(row,"small");
        rows.set(pkg,{row,input,hint});
        btn(row,getProfile?"Inherit limit":"Remove limit",()=>{
          input.value="";
          error.textContent="";
          if(!Object.hasOwn(getProfile?.().appMinutes||{},pkg)){
            row.remove();
            rows.delete(pkg);
          }
        });
        return input;
      };
      const update=()=>{
        if(!getProfile)return;
        const profile=getProfile(),base=profile.appMinutes||{};
        for(const pkg of Object.keys(base))if(!rows.has(pkg))add(pkg,"");
        for(const [pkg,{input,hint}] of rows){
          const minutes=base[pkg]??childDefault??profile.individual;
          input.placeholder=minutes===0?"Shared only":String(minutes??"");
          hint.textContent="Profile · "+(minutes===0?"shared only":(minutes??"default")+" minutes");
        }
      };
      for(const [pkg,value] of Object.entries(configured))add(pkg,value);
      const addLimit=pkg=>{
        if(!validPackage(pkg))return fail("Enter a valid Android app package.",name);
        if(rows.has(pkg))return fail("Use the existing daily minutes field for this package.",rows.get(pkg).input);
        error.textContent="";
        name.value="";
        const input=add(pkg,15);
        update();
        input.focus();
        input.select();
      };
      btn(area,"Add daily limit",()=>addLimit(name.value.trim()));
      btn(area,"Add Apple Music limit",()=>{
        const existing=rows.get(musicPackage);
        if(!existing)return addLimit(musicPackage);
        error.textContent="";
        existing.input.focus();
        existing.input.select();
      });
      const read=()=>{
        error.textContent="";
        const values={};
        for(const [pkg,{input}] of rows){
          if(!input.checkValidity())return fail("Enter whole minutes from 0 to 1440.",input);
          if(input.value!=="")values[pkg]=Number(input.value);
        }
        const packages=new Set([...Object.keys(getProfile?.().appMinutes||{}),...Object.keys(values)]);
        if(packages.size>200)return fail("Use at most 200 daily limits including inherited packages.",name);
        return values;
      };
      return {read,update};
    };
    const breakEditor=(parent,configured,profileBreaks)=>{
      const area=el(parent,"details");
      const title=el(area,"summary");
      el(area,"small","Pause apps children can open, including required apps, in the phone’s local time. Calls and hidden background apps stay available. On ordinary installs, only launcher shortcuts pause. Breaks only narrow the daily window.");
      const days=["Mon","Tue","Wed","Thu","Fri","Sat","Sun"];
      const mode=profileBreaks?select(area,"Break schedule",{
        inherit:"Follow profile",replace:"Replace for this child"
      },configured===undefined?"inherit":"replace"):null;
      const inherited=el(area,"div"),editor=el(area,"div");
      if(mode)el(editor,"small","This list replaces all profile breaks. Remove every break to skip profile breaks for this child.");
      const list=el(editor,"div"),rows=new Set();
      const error=el(editor,"p");
      error.setAttribute("role","alert");
      const fail=(message,field)=>{
        area.open=true;
        error.textContent=message;
        field.focus();
        return false;
      };
      const update=()=>{
        const follow=mode?.value==="inherit";
        const source=follow?profileBreaks():[];
        editor.hidden=follow;
        inherited.replaceChildren();
        if(follow){
          for(const rule of source)
            el(inherited,"p",rule.days.map(i=>days[i-1]).join(", ")+" · "+rule.start+"–"+rule.end);
          if(!source.length)el(inherited,"small","The selected profile has no breaks.");
        }
        title.textContent="Weekly breaks · "+(follow?"Follow profile · "+source.length:rows.size);
        error.textContent="";
        list.querySelectorAll("legend").forEach((legend,i)=>legend.textContent="Break "+(i+1));
      };
      const add=rule=>{
        const group=el(list,"fieldset");
        el(group,"legend");
        const week=el(group,"div");
        week.className="days";
        const boxes=days.map((day,i)=>{
          const box=field(week,day,"","checkbox");
          box.checked=rule.days.includes(i+1);
          return box;
        });
        const times=el(group,"div");
        times.className="grid";
        const start=field(times,"Break starts",rule.start,"time");
        const end=field(times,"Break ends",rule.end,"time");
        start.required=end.required=true;
        const row={boxes,start,end};
        rows.add(row);
        btn(group,"Remove break",()=>{rows.delete(row);group.remove();update()});
        return start;
      };
      btn(editor,"Add break",()=>{
        if(rows.size>=14)return fail("Use at most 14 weekly breaks. Edit or remove an existing break.",[...rows][13].start);
        const start=add({days:[1,2,3,4,5],start:"16:00",end:"17:00"});
        update();
        start.focus();
      });
      for(const rule of configured||[])add(rule);
      if(mode){
        let initialized=configured!==undefined;
        mode.onchange=()=>{
          if(!initialized && mode.value==="replace"){
            for(const rule of profileBreaks())add(rule);
            initialized=true;
          }
          update();
        };
      }
      update();
      const read=()=>{
        if(mode?.value==="inherit")return undefined;
        const result=[];
        for(const row of rows){
          const selected=row.boxes.flatMap((box,i)=>box.checked?[i+1]:[]);
          const start=row.start.value,end=row.end.value;
          if(!selected.length)return fail("Select at least one day for each break.",row.boxes[0]);
          if(!row.start.checkValidity() || !row.end.checkValidity() || start>=end)
            return fail("Choose a start and a later end on the same day.",row.start);
          if(result.some(r=>r.start<end && start<r.end && selected.some(day=>r.days.includes(day))))
            return fail("Breaks on the same day cannot overlap. Change the time or days.",row.start);
          result.push({days:selected,start,end});
        }
        error.textContent="";
        return result;
      };
      return {read,update};
    };
    const block=title=>{const item=el(main,"section");el(item,"strong",title);return item};
    try{
      if(document.hidden)return this.hideDashboard();
      if(this.h.connected===false)return this.lock();
      this.deadline=setTimeout(()=>{if(generation===this.generation)this.lock()},10000);
      let d;
      try{d=await call("read")}catch{
        if(generation===this.generation)this.lock();
        return;
      }
      if(generation!==this.generation)return;
      clearTimeout(this.deadline);
      if(document.hidden)return this.hideDashboard();
      if(this.h.connected===false)return this.lock();
      if(d.accessStamp){
        this.stamp=d.accessStamp;
        this.reportStamp=d.reportStamp;
        this.contactStamp=d.contactStamp;
        this.watch();
      }
      if(d.restoreHold){
        const hold=d.restoreHold;
        el(main,"h2","Review restored household");
        el(main,"p","Backup policy "+hold.revision+" · Phones held for verification · "+hold.phones);
        el(main,"p","Keep phones with a parent. They keep their saved policy while disconnected. A backup may contain old permissions, contact lists and network settings.");
        const warning="At startup Kids Phone isolated the restored phones and cleared old permissions, pending approvals, automation rules and Companion links. Resuming makes you, the Home Assistant owner, the sole parent with access. Text approvals start fresh and earlier texts stay hidden in kids mode. Every phone needs separate verification.";
        el(main,"p",warning);
        const numbers=values=>values?.length?values.join(", "):"None";
        const names={weekday:"Weekday minutes",weekend:"Weekend minutes",individual:"Per-app minutes",
          weekdayStart:"Weekday start",weekendStart:"Weekend start",end:"End time",appMinutes:"App limits in minutes",
          apps:"App access",dns:"Private DNS",vpn:"VPN package",offlineMinutes:"Offline parent minutes",
          onlineMinutes:"Online parent minutes",requests:"Requests",
          zones:"Zones",school:"School",texting:"Kids mode texting",media:"Message media",breaks:"Weekly breaks",warnings:"Time warnings"};
        const settings=(box,policy)=>{
          for(const [key,value] of Object.entries(policy)){
            if(deferred(key))continue;
            if(key==="explicitFilter"){
              el(box,"p",musicNotice+" The old filter preference has no effect.");
              continue;
            }
            const label=Object.hasOwn(names,key)?names[key]:key;
            if(value && typeof value==="object" && Object.keys(value).length){
              const group=el(box,"details");
              el(group,"summary",label);
              settings(group,value);
            }else{
              const text=value===true?"Yes":value===false?"No":value===""||typeof value==="object"?"None":String(value);
              el(box,"p",label+" · "+text);
            }
          }
        };
        const family=block("Shared texting numbers");
        el(family,"p",numbers(hold.family));
        el(main,"h2","Children and overrides");
        for(const [name,child] of Object.entries(hold.children)){
          const box=block(name+" · "+child.profile);
          el(box,"p","Additional texting numbers · "+numbers(child.numbers));
          if(Object.keys(child.overrides||{}).length){
            el(box,"strong","Overrides");
            settings(box,child.overrides);
          }else el(box,"small","All settings follow the profile.");
        }
        el(main,"h2","Saved profiles");
        for(const [name,profile] of Object.entries(hold.profiles)){
          const group=el(main,"details");
          el(group,"summary",name);
          settings(group,profile);
        }
        const box=block("Resume after review");
        if(hold.marker!==false){
          el(box,"p","Move kids_phone_restore out of the Home Assistant configuration folder, then refresh here. No restart is needed.");
        }else{
          const reviewed=field(box,"I reviewed the restored settings and contacts","","checkbox");
          reviewed.required=true;
          btn(box,"Resume household",async()=>{
            if(!reviewed.reportValidity() || !confirm("Resume this household? "+warning))return;
            const result=await call("restore_resume",{session:hold.session,expectedRevision:hold.revision,confirm:true});
            if(result?.ok!==true)throw Error();
            await this.refresh();
          });
        }
        btn(box,"Refresh status",()=>this.refresh());
        return;
      }
      const intro=(container,step,title,description)=>{
        if(step){
          const path=el(container,"ol");
          path.className="route";
          path.setAttribute("aria-label","Phone setup");
          ["Parent","Child","Connect","Confirm"].forEach((label,i)=>{
            const item=el(path,"li");
            el(item,"b","0"+(i+1));
            item.append(label);
            if(i+1===step)item.setAttribute("aria-current","step");
            if(i+1<step)item.className="done";
          });
        }
        const banner=el(container,"div");
        banner.className="intro";
        const copy=el(banner,"div");
        el(copy,"h2",title);
        el(copy,"p",description);
        banner.insertAdjacentHTML("beforeend",`<svg aria-hidden="true" viewBox="0 0 164 132" fill="none">
          <circle cx="85" cy="66" r="60" fill="#e2e8fa"/>
          <g stroke="#002fa7" stroke-width="3.5" stroke-linecap="round" stroke-linejoin="round">
            <rect x="55" y="9" width="63" height="114" rx="11" fill="#fff"/>
            <path d="M78 18h17m-15 95h13"/>
            <path d="M34 50 65 35l31 15v20Q96 90 65 104 34 90 34 70Z" fill="#002fa7"/>
            <path d="m52 68 9 9 18-20" stroke="#fff" stroke-width="5"/>
            <path d="M133 34h16m-8-8v16M21 89h10m-5-5v10"/>
          </g></svg>`);
      };
      if(d.setup){
        intro(main,1,"Set up Kids Phone","Start with your own Home Assistant account. You’ll choose a child and connect their phone next.");
        const box=el(main,"div");
        box.className="task";
        el(box,"h3","Your parent account");
        el(box,"p","You’ll be able to manage phones, approve requests and invite another parent.");
        btn(box,"Designate me as first parent",async()=>{await call("claim");await this.refresh()});
        return;
      }
      if(d.recovery){
        const recovery=block("Recover parent access");
        el(recovery,"p","No active parent has all permissions. As the Home Assistant owner, you can restore full access to your account. This removes inactive accounts’ grants and pending enrollments. Confirmed phones and child settings stay in place.");
        btn(recovery,"Recover full access",async()=>{
          if(!confirm("Grant full parent permissions to your Home Assistant owner account?"))return;
          await call("recover",{confirm:true});
          await this.refresh();
        });
        if(!d.rights)return;
      }
      const can=r=>d.rights.includes(r);
      const editTexting=can("profiles") && can("contacts");
      const textingEditor=(box,value,getProfile)=>{
        const options=getProfile?{"":"Follow profile",...textingModes}:textingModes;
        const choice=select(box,getProfile?"Child texting":"Profile texting",options,value??(getProfile?"":"approved"));
        choice.disabled=!editTexting;
        if(!editTexting)el(box,"small","Changing texting requires profile and contact permissions.");
        const hint=el(box,"small");
        hint.setAttribute("role","status");
        const update=()=>{
          const mode=choice.value || getProfile?.()?.texting || "approved";
          const source=getProfile?(choice.value?"Child override":"From profile"):"Profile default";
          const detail=mode==="off"?"Kids cannot view or send texts. When texting resumes, earlier messages stay hidden.":
            mode==="receive"?"Kids can read texts from approved numbers but cannot send. Phones without mode support get no approved numbers after sync.":
            "Kids can read and send one-to-one texts with approved numbers.";
          hint.textContent=source+" · "+textingModes[mode]+". "+detail+
            (mode==="approved"?"":" Temporary texting is inactive in this mode.");
          return mode;
        };
        choice.onchange=update;
        update();
        el(box,"small","Applies in kids mode after sync. Parent texting and phone calls stay available.");
        return {choice,update};
      };
      const installable=(phone,pkg)=>{
        const child=d.children[phone.child];
        const vpn=child?.overrides?.vpn??d.profiles?.[child?.profile]?.vpn;
        return validPackage(pkg) && !pkg.startsWith("io.homeassistant.companion.android") &&
          !["com.android.vending","com.android.settings","com.google.android.gm","com.google.android.gm.lite",vpn].includes(pkg);
      };
      const enroll=["manage","devices","contacts","location"].every(can);
      const save=async(op,args)=>{
        main.querySelector("#saved")?.remove();
        if(["child","family","profile","reset"].includes(op))args.expectedRevision=d.revision;
        await call(op,args);
        await this.refresh();
        if(root.querySelector("#error").textContent)return;
        const success=el(root.querySelector("main"),"p","Saved in Home Assistant. Phones report changes after sync.");
        success.id="saved";
        success.setAttribute("role","status");
        root.querySelector("#error").after(success);
      };
      const canPause=["manage","profiles","devices"].every(can);
      const pauseReports={
        unsupported:"Support unconfirmed. Update both Android apps and sync before relying on a pause.",
        pending:"Waiting for the phone to report this pause.",
        reported:"The phone reported the pause. Check the app on the phone to verify enforcement.",
        expired:"The pause has expired. Other app rules still apply.",
        clearing:"Waiting for the phone to report that the pause has cleared.",
        idle:"No pause requested."
      };
      const canReward=screenTime && canPause && can("unlock");
      const rewardReports={
        unsupported:"Update both Android apps and sync to check reward support.",
        pending:"Waiting for the phone to report this reward.",
        reported:"The phone reported this reward. Check the shared time balance on the phone.",
        clearing:"Waiting for the phone to report that the reward has cleared.",
        idle:"No active reward."
      };
      const fullRights=["manage","profiles","devices","unlock","contacts","updates","location"].every(can);
      const switchRule=child=>fullRights && !child?.zoneRestricted && child?.switchRule;
      const switchEditor=(parent,name,child)=>{
        const rule=switchRule(child);
        if(!rule)return;
        const labels={off:"Off",armed:"Armed",pending:"Pending approval",applied:"Applied",expired:"Expired",stale:"Review required"};
        if(!Object.hasOwn(labels,rule.state))return;
        const area=el(parent,"details");
        el(area,"summary","Profile automation · "+labels[rule.state]);
        const warning="Switching keeps child overrides and lasts until changed. A new policy revision invalidates other automation rules, temporary app, contact and schedule approvals, and pending package updates across the household.";
        const impactText=impact=>{
          if(impact===null)return "Some household rules are restricted. Ask a parent with access to all zones to review the impact.";
          const labels={pauses:"Pause rules",activePauses:"Running pauses",rewards:"Reward rules",
            switches:"Other profile switches",installs:"Installation approvals",requests:"Request records"};
          const rows=Object.entries(labels).filter(([key])=>Number.isInteger(impact?.[key]) && impact[key]>0)
            .map(([key,label])=>label+" · "+impact[key]);
          return rows.length?"Household items to review before switching. "+rows.join(" / "):"";
        };
        const compare=(box,target,preview)=>{
          el(box,"strong",child.profile+" → "+target);
          el(box,"small","Effective settings after saved overrides");
          const value=x=>x===undefined?"Unset":JSON.stringify(x);
          const diff=(field,before,after)=>{
            if(value(before)===value(after))return;
            if([before,after].every(x=>x && typeof x==="object" && !Array.isArray(x))){
              for(const key of new Set([...Object.keys(before),...Object.keys(after)]))
                if(!deferred(key))diff(field+" · "+key,Object.hasOwn(before,key)?before[key]:undefined,Object.hasOwn(after,key)?after[key]:undefined);
              return;
            }
            el(box,"p",field+" · "+value(before)+" → "+value(after));
          };
          const names={weekday:"Weekday minutes",weekend:"Weekend minutes",weekdayStart:"Weekday start",
            weekendStart:"Weekend start",end:"End time",individual:"Per-app minutes (0 means shared only)",
            onlineMinutes:"Online parent minutes",offlineMinutes:"Offline parent minutes",apps:"App access",
            appMinutes:"Daily app minutes",staleMinutes:"Report age limit in minutes",vpn:"VPN package",
            dns:"Private DNS host",requests:"Requests",school:"School",
            breaks:"Weekly breaks",zones:"Zones",texting:"Kids mode texting",media:"Message media",bonus:"Bonus minutes",warnings:"Time warnings"};
          for(const {field,before,after} of preview.changes)
            if(!deferred(field))diff(Object.hasOwn(names,field)?names[field]:field,before,after);
          if(!preview.changes.length)el(box,"p","The current effective settings match. Future edits to the target profile will apply.");
          if(rule.state!=="pending")el(box,"p",preview.automatic?
            "Can switch automatically. Active rules or approvals may still require review when triggered.":
            "A parent must approve the whole switch after the automation runs.");
          const impact=impactText(preview.impact);
          if(impact)el(box,"p",impact);
          el(box,"small",warning);
        };
        const expected={child:name,expectedRevision:d.revision,expectedId:rule.id};
        if(rule.state==="armed" || rule.state==="pending"){
          const armed=rule.state==="armed";
          el(area,"p",(armed?"Trigger":"Review")+" by "+new Date(rule.expires*1000).toLocaleString());
          compare(area,rule.target,rule);
          if(armed){
            el(area,"small","Copy this action into one trusted automation. Anyone who can trigger an unattended action with this ID can use it. Refresh status after triggering.");
            const code=el(area,"code","action: kids_phone.activate_profile\ndata:\n  rule: \""+rule.id+"\"");
            code.style.whiteSpace="pre-wrap";
            code.style.display="block";
          }else{
            el(area,"p","The current profile stays in place until a parent approves. Approval applies the new profile to all of this child’s phones on sync.");
            if(rule.impact!==null)btn(area,"Approve switch",async()=>{
              if(!confirm("Switch "+name+" to "+rule.target+" now? "+impactText(rule.impact)+" "+warning))return;
              try{
                await save("switch_approve",{...expected,reviewId:rule.reviewId});
              }catch(error){
                if(error?.code!=="invalid_request" || generation!==this.generation)throw error;
                area.querySelector("[role=alert]")?.remove();
                el(area,"p","Switch declined. The review expired or household settings changed. Refresh status and review the switch again.").setAttribute("role","alert");
              }
            });
          }
          btn(area,"Cancel switch",async()=>{
            if(confirm("Cancel the switch to "+rule.target+" for "+name+"?"))
              await save("switch_cancel",{...expected,reviewId:rule.reviewId});
          });
          return;
        }
        if(rule.state==="applied")el(area,"p","Saved "+rule.target+" in Home Assistant at policy "+rule.revision+". Check each phone’s report after sync.");
        if(["expired","stale"].includes(rule.state))el(area,"p","This action is no longer available. Review a new switch and replace the action in Home Assistant.");
        if(!rule.targets.length){
          el(area,"p","No other compatible profiles available. Check saved overrides and zone permissions.");
          return;
        }
        el(area,"small","Arm one switch for 24 hours. Review the proposed changes to see whether this switch can run automatically. Other changes wait up to 15 minutes for approval. Save edits before previewing.");
        const target=select(area,"Target profile",Object.fromEntries(rule.targets.map(x=>[x,x])),rule.targets[0]);
        const box=document.createElement("div");
        box.setAttribute("aria-live","polite");
        target.onchange=()=>box.replaceChildren();
        btn(area,"Preview switch",async()=>{
          box.replaceChildren();
          const selected=target.value;
          if(!rule.targets.includes(selected))return;
          const preview=await call("switch_preview",{child:name,target:selected,expectedRevision:d.revision});
          if(target.value!==selected)return;
          compare(box,selected,preview);
          btn(box,"Arm switch",async()=>{
            if(target.value===selected && confirm("Authorize one switch for "+name+" to "+selected+" within 24 hours? "+
              (preview.automatic?"This can run without another confirmation. ":"A parent must review after triggering. ")+warning))
              await save("switch_arm",{...expected,target:selected,expectedAutomatic:preview.automatic});
          });
        });
        area.append(box);
      };
      const rewardEditor=(parent,name,child)=>{
        const rule=child.rewardRule;
        if(!canReward || !rule || child.zoneRestricted)return;
        const area=el(parent,"details");
        const now=Date.now()/1000;
        const format=seconds=>new Date(seconds*1000).toLocaleString();
        const state=!rule.id?"Off":rule.stale?"Review required":rule.until>now?"Active":
          !rule.until && rule.expires>now?"Armed":"Expired";
        el(area,"summary","Automation reward · "+state);
        el(area,"small","Authorize a single grant of extra shared time on one phone. Schedules and individual app limits still apply. Rewards cannot start during a pending or active extra-time request or the waiting period after a denial.");
        el(area,"small","The action must run within 24 hours. The timer starts when it runs, even if the phone is offline. Changes reach the phone on sync. Refresh status to check for changes.");
        if(rule.id){
          el(area,"p","Phone · "+rule.device.slice(-8)+" · "+rule.minutes+" min");
          if(rule.stale)el(area,"p","Review the saved policy and arm a new reward to continue.");
          if(state==="Armed"){
            el(area,"p","Use by "+format(rule.expires));
            el(area,"small","Copy this action into a trusted automation. Each new reward needs its own rule ID.");
            const code=el(area,"code","action: kids_phone.grant_reward\ndata:\n  rule: \""+rule.id+"\"");
            code.style.whiteSpace="pre-wrap";
            code.style.display="block";
          }
          if(state==="Active")el(area,"p","Reward ends "+format(rule.until));
          if(["Armed","Active"].includes(state)){
            btn(area,"Cancel reward",async()=>{
              if(confirm("Cancel this reward for "+name+"? The phone may keep extra time until its next sync or the deadline."))
                await save("reward_cancel",{child:name,expectedId:rule.id,until:rule.until});
            });
          }
        }
        if(rule.next>now)el(area,"p","Next reward available · "+format(rule.next));
        if(rule.next>now || state==="Active" || state==="Armed")return;
        if(!rule.maxMinutes){
          el(area,"p","Enable extra-time requests and save the policy to allow rewards.");
          return;
        }
        const devices=Object.entries(d.devices).filter(([,v])=>v.child===name && v.confirmed && v.status?.timeReward===true && v.status.revision===d.revision);
        if(!devices.length){
          el(area,"p","Confirm a phone for this child, update both Kids Phone apps and sync the latest policy to enable rewards.");
          return;
        }
        const choices=Object.fromEntries(devices.map(([id])=>[id,"Phone · "+id.slice(-8)]));
        const phone=select(area,"Reward phone",choices,devices[0][0]);
        phone.required=true;
        const minutes=field(area,"Reward minutes",Math.min(rule.minutes || 5,rule.maxMinutes),"number");
        minutes.min=1;minutes.max=rule.maxMinutes;minutes.step=1;minutes.required=true;
        el(area,"small","Choose 1–"+rule.maxMinutes+" minutes. Save policy changes first. Any unattended automation with the rule ID can trigger this reward without further approval. Only share it with trusted editors. Each trigger starts a 24-hour wait for this child.");
        btn(area,"Arm reward",async()=>{
          if(!phone.reportValidity() || !minutes.reportValidity())return;
          if(confirm("Allow Home Assistant to grant "+minutes.value+" extra minutes once to "+name+" on "+choices[phone.value]+" within 24 hours without asking again?"))
            await save("reward_arm",{child:name,expectedRevision:d.revision,expectedId:rule.id,device:phone.value,minutes:Number(minutes.value)});
        });
      };
      const pauseEditor=(parent,name,child)=>{
        const rule=child.pauseRule;
        if(!canPause || !rule)return;
        const enabled=Boolean(rule.id);
        const area=el(parent,"details");
        el(area,"summary","Automation pause · "+(!enabled?"Off":rule.stale?"Review required":"On"));
        const format=seconds=>new Date(seconds*1000).toLocaleString();
        el(area,"small","Allow Home Assistant to pause optional apps on this child’s phones once per 24 hours. Calls and approved texts stay available. Ordinary installs only restrict launcher shortcuts.");
        el(area,"small","The timer starts when the action runs. Phones receive changes on sync and a phone that stays offline can miss the pause. Policy changes require new authorization.");
        if(rule.until>0){
          el(area,"p","Pause deadline · "+format(rule.until));
          btn(area,"Stop current pause",async()=>{
            if(confirm("End this pause for "+name+" at the next sync? Other limits stay in place."))
              await save("pause_stop",{child:name,expectedId:rule.id,until:rule.until});
          });
        }
        if(rule.next>Date.now()/1000)el(area,"p","Next eligible start · "+format(rule.next));
        if(enabled){
          el(area,"p","Saved rule · "+(rule.package==="*"?"All optional apps":rule.package)+" · "+rule.minutes+" min");
          if(rule.stale)el(area,"p","Review the saved policy and authorize the rule again before using it.");
          else{
            el(area,"small","Use this action in your Home Assistant automation. The rule ID identifies the saved action. It is not a password.");
            const code=el(area,"code","action: kids_phone.pause_apps\ndata:\n  rule: \""+rule.id+"\"");
            code.style.whiteSpace="pre-wrap";
            code.style.display="block";
          }
        }
        let targets={"*":"All optional apps"};
        const apps={...d.profiles[child.profile].apps,...child.overrides?.apps};
        for(const pkg of Object.keys(apps).sort()){
          if(["allow","ask"].includes(apps[pkg]) && installable({child:name},pkg))targets[pkg]=pkg;
        }
        if(enabled && !Object.hasOwn(targets,rule.package)){
          targets={"":"Choose a new target",...targets};
          el(area,"p","The saved app is no longer eligible. Choose an allowed app or disable the rule.");
        }
        const target=select(area,"Pause target",targets,!enabled?"*":Object.hasOwn(targets,rule.package)?rule.package:"");
        target.required=true;
        const minutes=field(area,"Pause minutes",rule.minutes,"number");
        minutes.min=1;minutes.max=60;minutes.step=1;minutes.required=true;
        el(area,"small","Choose 1–60 minutes. Save any changes to the child or profile first. Unattended automations can trigger this pause by ID. Direct callers need manage, profiles and devices permissions. Each save creates a new rule ID. Update your automation after saving. The 24-hour wait still applies.");
        const apply=(pkg,duration)=>save("pause_rule",{child:name,package:pkg,minutes:duration,
          expectedId:rule.id,expectedUntil:rule.until,expectedRevision:d.revision});
        btn(area,!enabled?"Enable automation pause":rule.stale?"Reauthorize automation pause":"Replace automation pause",async()=>{
          if(!target.reportValidity()||!target.value||!minutes.reportValidity())return;
          if(confirm("Allow Home Assistant to pause "+targets[target.value]+" for "+name+" for "+minutes.value+" minutes once per 24 hours without asking again?"))
            await apply(target.value,Number(minutes.value));
        });
        if(enabled)btn(area,"Disable automation pause",async()=>{
          if(confirm("Disable this automation pause for "+name+"? Phones receive changes on sync."))
            await apply("",0);
        });
      };
      // Keep the editor and its optimistic revision intact. Never combine
      // observations from another revision with the settings on this page.
      const phoneDetails=new Map(), familyReports=new Map(), policyReports=new Map();
      let latestPhones=d.devices, latestRevision=d.revision;
      const paintReport=(id,region,draw)=>{
        const initial=d.devices[id], next=latestPhones[id];
        const fragment=document.createDocumentFragment();
        if(!next || next.child!==initial.child)
          el(fragment,"p","Phone pairing changed. Refresh status to check this phone.");
        else if(next.rollbackDetected)
          el(fragment,"p","Sync blocked. Keep this phone with a parent and review recovery.");
        else if(latestRevision!==d.revision)
          el(fragment,"p","Settings changed. Refresh status before checking protection.");
        else draw(fragment,{...initial,schoolConfigured:false,...next},
          latestPhones===d.devices?d.studioReports?.[id]:next.studioStatus);
        if(region.textContent===fragment.textContent)return;
        if(region.querySelector("details[open]")){
          const details=fragment.querySelector("details");
          if(details)details.open=true;
        }
        region.replaceChildren(fragment);
      };
      if(d.livePhoneReports && this.reportStamp){
        this.phoneStamp=this.reportStamp;
        this.updatePhones=(phones,revision)=>{
          latestPhones=phones;
          latestRevision=revision;
          for(const draw of phoneDetails.values())draw();
          for(const draw of familyReports.values())draw();
          for(const draw of policyReports.values())draw();
        };
      }
      const reportNotice=parent=>{
        if(!this.reportStamp)return;
        const notice=el(parent,"p","Phone reports or policy changed. Save any edits, then refresh status before relying on these results.");
        notice.className="report-change";
        notice.hidden=true;
      };
      reportNotice(main);
      main.querySelector(".report-change")?.setAttribute("role","status");
      btn(main,"Refresh status",()=>{if(!this.contactsOpen||discardDraft())return this.refresh()});
      const refresh=main.lastElementChild;
      const clearCodes=[];
      const accounts=new Map(),pairing=new Map(),confirmations=new Map(),devicePanels=new Map(),childPanels=new Map();
      let addForm,parentPanel,familyPanel,profilesPanel,openDirectory,discardDraft=()=>true;
      if(Object.keys(d.restorePhones||{}).length){
        el(main,"h2","Phones awaiting restore");
        el(main,"p","Review and save the child’s settings first. Keep previously revoked phones disconnected. Reconnect one phone at a time. On a trusted phone, unlock the agent with the offline PIN, choose Get restore code and refresh here.");
        el(main,"small","Request a fresh code after any policy revision change. Replacement codes keep the original three-minute deadline and attempt count. After three incorrect entries, wait for the deadline before requesting a new code.");
        const warning="The server policy revision may advance and invalidate temporary approvals and automation rules across the household. Other held phones stay disconnected.";
        el(main,"small",warning);
        for(const [device,phone] of Object.entries(d.restorePhones)){
          const target=phone.child+" · "+device.slice(-8);
          const box=block(target);
          el(box,"p","Phone policy · "+(phone.revision||"Unknown")+" · Server policy · "+d.revision);
          const discard=()=>{
            const danger="Only discard previously revoked or retired phones. This permanently blocks future sync with this registration. Restrictions stay on the phone and an already managed phone cannot pair with a fresh QR code.";
            el(box,"small",danger);
            btn(box,"Discard restored registration",async()=>{
              if(!confirm("Discard the restored registration for "+target+"? "+danger))return;
              const result=await call("restore_discard",{device,expectedRevision:d.revision,confirm:true});
              if(result?.ok!==true)throw Error();
              await this.refresh();
            });
          };
          if(!(phone.expires>Date.now()/1000)){
            el(box,"small","Waiting for a fresh code from this phone.");
            discard();
            continue;
          }
          const deadline=new Date(phone.expires*1000).toLocaleString();
          const locked="Three attempts used. Wait until "+deadline+" before requesting another code.";
          if(phone.attempts>=3){
            el(box,"small",locked);
            discard();
            continue;
          }
          el(box,"small","Match the phone and child. Code expires "+deadline+". Attempts left · "+(3-phone.attempts));
          const entry=field(box,"Restore code","","password");
          entry.autocomplete="off";
          entry.spellcheck=false;
          entry.autocapitalize="none";
          const message=el(box,"p","");
          message.setAttribute("role","alert");
          const verify=el(box,"div");
          btn(verify,"Confirm restored phone",async()=>{
            const code=entry.value.trim().toLowerCase();
            entry.value="";
            if(!/^[0-9a-f]{8}$/.test(code)){
              message.textContent="Enter eight characters using 0–9 and A–F. No attempt was used.";
              entry.focus();
              return;
            }
            if(phone.expires<=Date.now()/1000){
              message.textContent="Code expired. Request another code and refresh here.";
              return;
            }
            if(!confirm("Reconnect "+target+" to the reviewed settings? "+warning))return;
            message.textContent="";
            const result=await call("restore_confirm",{device,code,expectedRevision:d.revision});
            if(result?.ok===false){
              message.textContent=result.remaining>0?
                "Code did not match. Attempts left · "+result.remaining:
                locked;
              if(result.remaining===0){
                entry.disabled=true;
                verify.hidden=true;
              }else entry.focus();
              return;
            }
            if(result?.ok!==true)throw Error();
            await this.refresh();
            if(generation+1!==this.generation || !root.querySelector("#error") || root.querySelector("#error").textContent)return;
            const notice=el(root.querySelector("main"),"p","Restored phone confirmed. Sync twice, refresh here and verify restrictions on the phone.");
            notice.setAttribute("role","status");
            root.querySelector("#error").after(notice);
          });
          discard();
        }
      }
      const repairEditor=(parent,device,phone)=>{
        const repair=phone.credentialRepair;
        const child=d.children[phone.child];
        if(!fullRights || !phone.confirmed || !repair || !child || child.zoneRestricted || child.zoneMissing ||
            !["idle","scan","confirm"].includes(repair.state))return;
        const area=el(parent,"details");
        el(area,"summary","Repair phone credential");
        const target=phone.child+" · "+device.slice(-8);
        const warning="Only final confirmation replaces the credential. The original loses sync access. Home Assistant removes pending requests, installation approvals and the reward rule for this phone. Local requests may retry and saved grants may last until sync or expiry.";
        el(area,"p","Keep "+target+" with you. Unlock Android and retry Sync now first. Use repair only if the saved credential remains unreadable.");
        el(area,"small",warning+" The phone keeps its local restrictions. Never share the QR or code.");
        const args={device,expectedRevision:d.revision};
        const pending=({id,expires,qr})=>{
          if(typeof id!=="string" || !/^[a-f0-9]{32}$/.test(id) || !Number.isFinite(expires))throw Error();
          const expected={...args,expectedId:id};
          const content=el(area,"div");
          const message=el(area,"p");
          message.setAttribute("role","alert");
          const expired=()=>{
            if(Date.now()<expires*1000)return false;
            content.replaceChildren();
            message.textContent="Repair expired. Refresh status to start again.";
            return true;
          };
          if(expired())return;
          el(content,"small","Expires "+new Date(expires*1000).toLocaleString()+". Refresh status after scanning.");
          if(qr){
            el(content,"p","On "+target+", unlock parent mode with the offline PIN and choose Scan repair QR.");
            const img=el(content,"img");
            img.alt="Single-use repair code. Scan on the selected phone.";
            img.src=qr;
            setTimeout(()=>{img.remove();expired()},Math.min(180000,expires*1000-Date.now()+1));
          }else if(repair.state==="scan"){
            el(content,"p","Waiting for a scan. If the QR is gone, cancel this repair and start again.");
          }else{
            el(content,"p","Match the child and phone suffix on "+target+" and enter the eight-character code from the phone. Attempts left · "+(3-repair.attempts));
            const input=field(content,"Repair code","","password");
            input.autocomplete="off";
            input.autocapitalize="none";
            input.spellcheck=false;
            btn(content,"Confirm repair",async()=>{
              const code=input.value.trim().toLowerCase();
              input.value="";
              if(expired())return;
              if(!/^[0-9a-f]{8}$/.test(code)){
                message.textContent="Enter eight characters using 0–9 and A–F. No attempt was used.";
                input.focus();
                return;
              }
              if(!confirm("Replace the phone credential for "+target+"? "+warning) || expired())return;
              const result=await call("repair_confirm",{...expected,code});
              if(result?.ok===false && [1,2].includes(result.remaining)){
                message.textContent="Code did not match. Attempts left · "+result.remaining;
                input.focus();
                return;
              }
              if(result?.ok!==true && !(result?.ok===false && result.remaining===0))throw Error();
              await this.refresh();
              if(generation+1!==this.generation || !root.querySelector("#error") || root.querySelector("#error").textContent)return;
              const notice=el(root.querySelector("main"),"p",result.ok?
                "Phone credential replaced. Sync twice, refresh status and verify restrictions on "+target+".":
                "Repair ended after three incorrect codes. The original credential is unchanged.");
              notice.setAttribute("role",result.ok?"status":"alert");
              root.querySelector("#error").after(notice);
            });
          }
          btn(content,"Cancel repair",async()=>{
            if(confirm("Cancel the credential repair for "+target+"? The original credential stays unchanged."))
              await save("repair_cancel",expected);
          });
        };
        if(repair.state!=="idle")return pending({id:repair.id,expires:repair.expires});
        el(area,"small","The QR and confirmation share a three-minute window. Three incorrect codes end the repair.");
        const start=el(area,"div");
        btn(start,"Create repair QR",async()=>{
          if(!confirm("Create a one-time repair QR for "+target+"? "+warning))return;
          const result=await call("repair_begin",{...args,expectedId:""});
          if(typeof result?.qr!=="string" || !result.qr.startsWith("data:image/png;base64,"))throw Error();
          start.remove();
          pending(result);
        });
      };
      const firstDevice=el(main,"h2","Devices · policy "+d.revision);
      for(const [id,v] of Object.entries(d.devices)){
        const b=block(v.child+" · "+id.slice(-8));
        devicePanels.set(id,b);
        if(!v.confirmed)el(b,"p","Enter the latest code from the phone. If it disappeared, unlock parent mode on the phone and choose Get replacement code. The original three-minute deadline still applies.");
        if(v.rollbackDetected){
          el(b,"p","Sync blocked. This phone reported policy "+v.status.revision+" ahead of the server. Isolate Home Assistant and follow the backup restore procedure. Editing the policy cannot clear this hold.");
          if(can("devices"))btn(b,"Revoke access",()=>confirm("Disconnect this phone? Local restrictions will remain.")&&save("revoke",{device:id}));
          continue;
        }
        if(v.confirmed && can("devices") && can("manage")){
          const section=el(b,"details");
          accounts.set(id,section);
          el(section,"summary","Accounts");
          const checks=v.accountChecks||{}, current=v.accountSetup;
          const fresh=Number.isFinite(checks.at)&&Math.abs(Date.now()/1000-checks.at)<1800;
          const ready=fresh && checks.google && !checks.restricted && !checks.otherAdmin;
          el(section,"h3","Google accounts on "+v.child+"’s phone");
          el(section,"p",!fresh?"Waiting for a recent account check. In Agent parent mode choose Check account requests after the first sync.":
            !checks.google?"Google sign-in is unavailable.":checks.restricted?"Android blocks account changes. Check device policy.":
            checks.otherAdmin?"Another administrator is active. Resolve the conflict before continuing.":
            checks.owner?"Kids Phone manages this device.":"Ordinary install · Android account changes remain available outside Kids Phone.");
          if(checks.emmInstalled||checks.androidPolicy)
            el(section,"p","Management software detected · "+[checks.emmInstalled?"ManageEngine":"",checks.androidPolicy?"Android Device Policy":""].filter(Boolean).join(", ")+". Installation alone does not prove enrollment.");
          el(section,"small","Use Android Settings for the full account list. Kids Phone never collects Google passwords. App rules apply to the whole app, including all accounts in it.");
          if(v.sharedAccounts){
            el(section,"h4","Accounts shared from this phone");
            for(const email of v.sharedAccounts.names)el(section,"p",email);
            if(!v.sharedAccounts.names.length)el(section,"small","No accounts visible to the Agent.");
            el(section,"small","Partial list · Shared until "+new Date(v.sharedAccounts.until*1000).toLocaleTimeString());
          }
          const submit=args=>save("account_setup",{device:id,expectedId:current?.id||"",...args});
          const labels={queued:"Waiting for a parent on this phone",review:"Ready for parent review",opening:"Check Android sign-in or account settings",confirmed:"Parent verified the change",cancelled:"Parent reported no change",failed:"Setup failed",expired:"Request expired"};
          if(current){
            const status=el(section,"div");status.className="sheet";
            el(status,"strong",(current.action==="add"?"Add ":"Review removal of ")+current.email);
            el(status,"p",labels[current.stage]||"Check on phone");
            el(status,"small","Refresh status for the latest report. Cancelling cannot close a Google screen already open.");
            btn(status,["queued","review","opening"].includes(current.stage)?"Cancel account request":"Clear account request",
                ()=>submit({action:"cancel"}));
          }
          if(!current && ready){
            const form=el(section,"div");form.className="sheet";
            const action=select(form,"Account action",{add:"Add Google account",remove:"Review account removal"},"add");
            const kind=select(form,"Account type",{personal:"Personal Gmail",workspace:"Google Workspace",school:"School",supervised:"Supervised child"},"personal");
            const email=field(form,"Intended email address","","email");
            email.required=true;email.maxLength=254;email.autocomplete="off";
            const warning=el(form,"p");
            const reviewed=field(form,"I checked the account policy and authorize this request","","checkbox");
            btn(form,"Send to phone",()=>submit({action:action.value,kind:kind.value,email:email.value.trim(),reviewed:reviewed.checked}));
            const send=form.lastElementChild;
            const validate=()=>{send.disabled=!reviewed.checked||!email.checkValidity()||!email.value.includes(".")};
            const describe=()=>{
              warning.textContent=action.value==="remove"?"Android Settings opens for a parent. Removing an account can erase its local data.":
                ({personal:"Complete Google sign-in on the phone.",workspace:"Check Google Admin → Devices → Mobile & endpoints → Settings → Third-party integrations → Android EMM for this user. Stop if enrollment is required.",
                  school:"Ask the school whether enrollment or a work profile is mandatory before signing in.",
                  supervised:"Family Link is optional for other accounts. Check Google’s supervision requirements for this child."})[kind.value];
              reviewed.checked=false;validate();
            };
            action.onchange=kind.onchange=email.oninput=describe;
            reviewed.onchange=validate;describe();
          }
          el(section,"p","Unlock parent mode in the Agent and tap Check account requests within 15 minutes. Complete the change in Android, then report the result on the phone.");
          const relay=el(section,"details");
          el(relay,"summary","Android Relay readiness");
          if(!fresh||!checks.relay)el(relay,"p","No recent report for a configured Relay staging package.");
          else {
            for(const [key,label] of Object.entries({camera:"QR camera",sms:"SMS read",images:"Full photo access",notifications:"Notifications",location:"Location",precise:"Precise location"}))
              el(relay,"p",label+" · "+(checks[key]?"Granted":"Not granted"));
            el(relay,"small","Pair with Mac Relay, select sources there, then start a visible sharing session in Relay. Permission checks cannot verify pairing or a running session. Automatic RCS archiving is unavailable.");
          }
        }
        repairEditor(b,id,v);
        if(v.confirmed)reportNotice(b);
        if(v.confirmed && switchRule(d.children[v.child])?.state==="applied" && ["reported","pending"].includes(v.switchStatus))
          el(b,"p",v.switchStatus==="reported"?"Profile switch · Phone reported the saved revision. Verify restrictions on the phone.":
            "Profile switch · Waiting for the phone to report the new revision.");
        if(canReward && v.confirmed && d.children[v.child]?.rewardRule && !d.children[v.child].zoneRestricted && Object.hasOwn(rewardReports,v.rewardStatus))
          el(b,"p","Automation reward · "+rewardReports[v.rewardStatus]);
        if(canPause && v.confirmed && Object.hasOwn(pauseReports,v.pauseStatus))
          el(b,"p","Automation pause · "+pauseReports[v.pauseStatus]);
        const evidence=el(b,"div");
        const drawEvidence=(b,v)=>{
          el(b,"p","Last report "+(v.last?new Date(v.last*1000).toLocaleString():"pending"));
          if(v.confirmed)el(b,"p","Agent report · "+v.freshness+" (stale after "+v.staleMinutes+" min)");
          if(screenTime && v.confirmed && v.appMinutesConfigured===true && v.status?.appMinutes!==true)
            el(b,"p","Daily app limits configured. Update both Kids Phone apps and sync. This phone has not reported support for package-specific limits. Older versions may still allow the app under the default limit.");
          if(v.confirmed && v.breaksConfigured===true && v.status?.scheduleBreaks!==true)
            el(b,"p","Weekly breaks configured. This phone has not reported support. Update both Kids Phone apps and sync before relying on breaks.");
          if(v.confirmed && v.scheduleRequestsConfigured===true && v.status?.scheduleExceptions!==true)
            el(b,"p","Schedule requests are enabled but this phone has not reported support for exceptions. Update both Kids Phone apps and sync.");
          if(v.confirmed && v.installRequestsConfigured===true && v.status?.installRequests!==true)
            el(b,"p","Installation requests are enabled but this phone has not reported support. Update the agent and sync.");
          if(v.confirmed && v.appRequestsConfigured===true && v.status?.appRequests!==true)
            el(b,"p","App requests are enabled but this phone has not reported support for temporary access. Update both Kids Phone apps, prepare the kiosk again and sync.");
          const current=v.freshness==="recent" && Number.isInteger(v.status?.revision) && v.status.revision===d.revision;
          if(v.confirmed){
            if(!current)
              el(b,"small","Sync the current policy before checking default apps and SMS permissions.");
            else {
              if(v.status.home!==true)
                el(b,"p",(v.status.home===false?"Kids Phone is not the default launcher.":"Default launcher unconfirmed.")+
                  " Check the default Home app in parent mode, select Kids Phone and sync before handoff.");
              if(v.status.sms!==true)
                el(b,"p",(v.status.sms===false?"Default SMS role unconfirmed. The phone reported another default or no SMS role.":"Default SMS role unconfirmed.")+
                  " Select Kids Phone as the default SMS app in parent mode and sync. Another app may expose private messages.");
            }
          }
          if(v.confirmed && can("contacts") && Object.hasOwn(textingModes,v.textingMode)){
            el(b,"p","Requested texting · "+textingModes[v.textingMode]);
            const observed=current && Object.hasOwn(textingModes,v.status?.agentTexting)?v.status.agentTexting:null;
            if(observed){
              el(b,"p","Agent reported · "+textingModes[observed]);
              if(observed!==v.textingMode)
                el(b,"small","The last report differs from the base rule. Check Messages schedules and sync before handoff.");
            }else if(current && v.status.parent!==true)
              el(b,"small","Texting mode unconfirmed. Update both apps and sync.");
            if(!current)
              el(b,"small","Waiting for a recent report for this policy. Sync before relying on texting restrictions.");
            if(v.status?.textingModes!==true)
              el(b,"small","Texting mode support unconfirmed. Update both Kids Phone apps and sync."+
                (v.textingMode==="receive"?" Receive only falls back to no approved numbers on unsupported phones after sync.":""));
            else if(current)
              el(b,"small","Phone reports texting mode support. Check restrictions on the phone in kids mode.");
            if(current){
              const required={smsRead:"read",smsReceive:"receive"};
              if((observed??v.textingMode)==="approved"){
                required.smsSend="send";
                if(v.status.sms===true && v.status.smsSend===true)
                  el(b,"p",v.status.smsLine===true?"Default SIM for texts selected. Carrier delivery is unverified.":
                    v.status.smsLine===false?"Read only · Choose a default SIM for texts in Android settings in parent mode, then sync.":
                    "Default SMS line unconfirmed. Update both Kids Phone apps and sync.");
              }
              const missing=[],unknown=[];
              for(const [key,label] of Object.entries(required)){
                if(v.status[key]===false)missing.push(label);
                else if(v.status[key]!==true)unknown.push(label);
              }
              const warnings=[];
              if(missing.length)warnings.push("Missing SMS permissions · "+missing.join(", ")+".");
              if(unknown.length)warnings.push("Unknown SMS permissions · "+unknown.join(", ")+".");
              if(warnings.length){
                if(v.status.smsRead!==true || v.status.smsReceive!==true)
                  warnings.push("Receiving and retaining private messages for parent review requires SMS access even when texting is off.");
                if(unknown.length)warnings.push("Update both Kids Phone apps.");
                el(b,"p",warnings.join(" ")+" Check SMS permissions for Kids Phone in parent mode and sync before handoff.");
              }else el(b,"small","Phone reports SMS permissions for "+Object.values(required).join(", ")+". Test messaging on the phone before handoff.");
            }
          }
          if(v.confirmed && (v.textingMode??"approved")==="approved" && v.contactRequestsConfigured===true && v.status?.contactRequests!==true)
            el(b,"p","Contact requests are enabled but this phone has not reported support for temporary texting. Update both Kids Phone apps and sync.");
          if(v.status){
            const answer=k=>v.status[k]===true?"yes":v.status[k]===false?"no":"unknown";
            const rev=v.status.revision||0;
            if(v.schoolConfigured && can("location")){
              const access=v.status.schoolAccess;
              el(b,"p",access===false?"School zone · Agent location permission missing. Grant precise location all the time in parent setup. The normal schedule applies without a reliable fix.":
                access===true?"School zone · Agent location permission granted. This does not confirm a fresh location or an active restriction.":
                "School zone · Agent location permission unknown. Update the agent and sync to check.");
            }
            el(b,"p","Requested policy "+d.revision+" · saved on device "+(rev||"pending")+
              (rev===d.revision?" · saved revision matches":" · check sync"));
            el(b,"small","Reported by phone · Device Owner "+answer("owner")+" · kiosk locked "+answer("kiosk")+
              " · default launcher "+answer("home")+" · default SMS "+answer("sms"));
            const dialer=v.freshness==="recent" && rev===d.revision && !v.rollbackDetected?v.status.dialerReady:null;
            el(b,dialer===false?"p":"small",dialer===false?
              "Check calling before handoff. Review the default Phone app, outgoing call restrictions and kiosk access.":
              dialer===true?"Dialer checks passed. Verify calls on the phone.":
              "Dialer access unconfirmed. Update the Agent and sync.");
            const mode=v.status.parent===true?"Parent mode":
              v.status.owner===false?"Ordinary installation":
              v.status.managed===false?"Managed kiosk off":
              v.status.managed!==true || v.status.owner!==true || v.status.parent!==false?"Mode unknown":
              v.status.kiosk===true?"Kids mode · kiosk locked":
              v.status.kiosk===false?"Kids mode · kiosk unlocked":"Kids mode · lock state unknown";
            el(b,"p","Last reported mode · "+mode);
            el(b,"small","Managed kiosk configured "+answer("managed")+" · parent mode "+answer("parent"));
            if(v.status.lockInterrupted===true)
              el(b,"p","Kiosk lock was interrupted during kids mode. Keep this phone with a parent. Check the launcher and restrictions, then release and prepare the test kiosk again before retesting.");
            if(v.freshness!=="recent")
              el(b,"small","No recent report. Sync the phone to check kiosk safeguards.");
            else if(rev!==d.revision)
              el(b,"small","Waiting for kiosk safeguards from the requested policy revision.");
            else if(v.status.parent===true)
              el(b,"small","Check safeguards again after the parent session ends.");
            else if(v.status.owner===false || v.status.managed===false)
              el(b,"small","Managed safeguards are off.");
            else if(v.status.owner===true && v.status.managed===true && v.status.parent===false){
              el(b,"small","Activity launch guard matched "+answer("activityGuard")+
                " · all required system restrictions present "+answer("systemGuard"));
              el(b,"small","The expected configuration keeps the lock screen and power menu available, limits activity launches and restricts lock-screen notifications.");
              if(v.status.kiosk!==true || v.status.activityGuard!==true || v.status.systemGuard!==true)
                el(b,"small","Kiosk safeguards need attention. Check the agent on this phone.");
            }else el(b,"small","Kiosk safeguard status unknown. Check the agent version and sync.");
            if(v.status.owner===true){
              const incoming=v.freshness==="recent" && rev===d.revision && !v.rollbackDetected?v.status.phoneStateAccess:null;
              el(b,incoming===false?"p":"small",incoming===false?
                "Incoming calls may be hidden in kiosk mode. In parent mode, allow Phone access for the Agent and test a call.":
                incoming===true?"Agent Phone permission granted. Test incoming calls before handoff.":
                "Incoming call permission unconfirmed. Update the Agent and sync.");
              const access=v.freshness==="recent"?v.status.exactAlarms:undefined;
              el(b,"small",access===true?
                "Alarms & reminders available. This does not confirm on-time enforcement.":
                access===false?
                "Alarms & reminders unavailable. Temporary apps and schedule exceptions need this permission. Android may delay automatic return. In parent mode, open Alarms & reminders for Kids Phone Agent, then sync.":
                "Alarms & reminders status unknown. Update the agent and sync to check timer access.");
            }
            if(v.status.owner===true){
              if(screenTime)el(b,"small","Agent usage access "+answer("usage"));
              if(v.freshness!=="recent" || rev!==d.revision){
                el(b,"small","Network settings unverified. Sync this phone with the current policy.");
              }else if(can("manage") && can("profiles")){
                const status=v.status;
                const vpn=v.vpnRequested===true?"VPN lockdown matched "+answer("vpn"):
                  v.vpnRequested===false?"No managed VPN requested · Always-on VPN configured "+answer("vpnConfigured"):
                  "VPN request unknown";
                el(b,"small","Private DNS and settings restrictions matched "+answer("dns")+" · "+vpn);
                const setupConflict=status.networkJournal===true && status.networkSetupMatches===false;
                const mismatch=setupConflict || status.dns===false || (v.vpnRequested===true &&
                  (status.vpn===false || status.vpnConfigured===false)) ||
                  (v.vpnRequested===false && status.vpnConfigured===true);
                if(mismatch){
                  el(b,"p","Network settings need attention. "+
                    (setupConflict?"The saved network setup no longer matches. Managed kids mode will pause apps. Check the DNS and VPN settings in parent mode before restoring or applying changes, then sync.":
                      status.networkJournal===true?
                      "Review the saved setup in parent mode. Restore only after checking DNS and VPN ownership, then apply the current policy and sync.":
                      "Check existing DNS and VPN settings in parent mode before applying a new setup. Sync again after changes."));
                }else if(status.dns!==true || typeof v.vpnRequested!=="boolean" ||
                  typeof status.vpnConfigured!=="boolean" || (v.vpnRequested && status.vpn!==true)){
                  el(b,"small","Network report incomplete. Update the agent and sync.");
                }
              }
            }else if(v.status.owner===false)el(b,"small","Ordinary installation cannot enforce DNS or VPN lockdown.");
            el(b,"small","A saved policy or settings match alone cannot verify enforcement.");
          }
          if(v.confirmed && can("manage") && can("profiles") && v.requestedApps){
            const names=Object.keys(v.requestedApps).sort();
            const appList=el(b,"details");
            el(appList,"summary","Configured apps · "+names.length);
            const freshPolicy=Number.isInteger(v.status?.revision) && v.status.revision===d.revision;
            const observed=freshPolicy?v.status.apps||{}:{};
            if(!names.length)el(appList,"small","No apps are configured for this child.");
            else{
              if(!freshPolicy)el(appList,"small","Waiting for the phone to report this policy revision. Earlier observations are hidden.");
              else if(v.freshness==="stale")el(appList,"small","This report is stale. Sync the phone before relying on these observations.");
              el(appList,"small","Missing means the agent could not find the app. Android may limit app visibility. Unreported means there is no observation for the requested policy.");
              if(names.length>40)el(appList,"small","The phone reports only the first 40 configured packages in alphabetical order.");
              const labels={
                missing:"Missing",protected:"Protected from suspension",suspended:"Suspended",
                external:"Externally suspended",failed:"Change failed",parent:"Parent mode",
                limited:"Limited to shortcuts",hidden:"Off kiosk allowlist",allowed:"On kiosk allowlist",
                paused:"Paused",unprepared:"Prepare kiosk again",reserved:"Reserved for parents"
              };
              // Classify only current kids-mode readbacks. A paused app may be
              // following a schedule, and an Ask app may have a temporary grant.
              const check=freshPolicy && v.freshness==="recent" && v.status.parent===false;
              const managed=v.status?.owner===true && v.status?.managed===true;
              const locked=check && managed && v.status.home===true && v.status.kiosk===true && v.status.lockInterrupted===false &&
                v.status.activityGuard===true && v.status.systemGuard===true;
              if(locked){
                el(appList,"small","Phone reported a locked kiosk with matching safeguards. Check each app on the phone after syncing.");
              }else{
                const action=!freshPolicy || v.freshness!=="recent"?"Sync again for a current report.":
                  v.status.parent===true?"Return to kids mode and sync again.":
                  v.status.owner===false || v.status.managed===false?"A managed Device Owner kiosk is required.":
                  "Keep the phone with a parent and check the kiosk safeguards.";
                el(appList,"p","Kiosk enforcement unverified. "+action);
              }
              el(appList,"small","The kiosk allowlist shows which apps Android permits in lock task mode. The launcher can still restrict access. Test shortcuts and links on the phone.");
              if(screenTime && check && managed && v.status.usage!==true && names.some(pkg=>["allow","ask"].includes(v.requestedApps[pkg]))){
                el(appList,"p",v.status.usage===false?
                  "Agent usage access is off. Optional apps should pause. Check the phone before handoff.":
                  "Agent usage access is unknown. Check app limits on the phone and sync again.");
              }
              const advice=(rule,state)=>{
                if(!check)return "";
                if(state==="reserved")return "Reserved for parents. Choose another app.";
                if(state==="failed")return "The agent could not verify this rule. Check the app on the phone and sync again.";
                if(state==="missing" && ["allow","ask"].includes(rule))
                  return "Check installation and app visibility in parent mode.";
                if(state==="limited" && rule==="block")
                  return "Only the shortcut is restricted. Blocking requires a prepared Device Owner kiosk.";
                if(state==="external")return "Another administrator suspended this app. Check that policy before changing access.";
                if(!managed)return "";
                if(state==="protected")return "The agent cannot suspend this app. Review its system or essential role before relying on Block.";
                if(state==="unprepared")return "Prepare the kiosk again in parent mode and sync.";
                if(state==="suspended" && rule!=="block")
                  return "The agent still reports a block. Check suspension on the phone and sync.";
                if(rule==="block" && ["allowed","hidden","paused"].includes(state))
                  return "The requested block was not reported. Check suspension on the phone.";
                if(["hide","install"].includes(rule) && state==="allowed")
                  return "The phone still lists this app as allowed. Check kiosk preparation.";
                if(["allow","ask"].includes(rule) && state==="hidden")
                  return "The phone still reports this app as hidden. Check kiosk preparation.";
                return "";
              };
              let issues=0,unknown=0;
              for(const pkg of names){
                const row=el(appList,"p");
                el(row,"strong",pkg===musicPackage?"Apple Music · "+pkg:pkg);
                if(pkg===musicPackage)el(row,"small",musicNotice);
                el(row,"small","Requested · "+v.requestedApps[pkg]+" · Last observation · "+(labels[observed[pkg]]||"Unreported"));
                const hint=advice(v.requestedApps[pkg],observed[pkg]);
                if(hint){
                  issues++;
                  el(row,"span",hint);
                }else if(!observed[pkg])unknown++;
              }
              if(issues){
                const warning=el(b,"p","App controls need attention · "+issues+". Open Configured apps for details before returning this phone.");
                warning.setAttribute("role","status");
                appList.before(warning);
              }
              if(check && unknown)appList.before(el(b,"small","Apps without a report · "+unknown+". Check these on the phone."));
            }
          }
        };
        if(v.confirmed){
          phoneDetails.set(id,()=>paintReport(id,evidence,drawEvidence));
          phoneDetails.get(id)();
        }
        const versionCode=n=>Number.isSafeInteger(n)&&n>0&&n<=2100000000;
        const agent=v.status?.agent,launcher=v.status?.launcher;
        const observed="Agent "+(versionCode(agent)?agent:"unknown")+" · Launcher "+(versionCode(launcher)?launcher:"unknown");
        if(v.confirmed)el(b,"small","Last reported version codes · "+observed);
        const canInstall=v.confirmed && ["manage","profiles","updates","devices"].every(can);
        const claim=v.lastPlatformClaim;
        const known=versionCode(agent)&&versionCode(launcher);
        if(v.confirmed && v.freshness==="recent" && known && agent!==launcher)
          el(b,"p","Version mismatch. Keep the phone with a parent. Check both apps and use a trusted repair pair newer than both installed versions.");
        if(canInstall && versionCode(claim?.version)){
          el(b,"small","Last paired approval consumed · version "+claim.version+" · "+new Date(claim.at*1000).toLocaleString());
          if(claim.reported!==true || v.freshness!=="recent" || !known)
            el(b,"p","Installation unconfirmed. Sync again to report both installed versions.");
          else if(agent===launcher){
            if(agent===claim.version)
              el(b,"small","Both reported codes match the last claimed version. Check the signer and kiosk on the phone before returning it.");
            else if(agent<claim.version)
              el(b,"p","Both apps still report an older version. Check Android for a pending or failed install before approving another update.");
            else
              el(b,"p","Both apps report a newer version than the last claim. Verify the update source and signer on the phone.");
          }
        }
        if(canInstall && (v.platformApproval || v.apkApproval))
          el(b,"small","Only one installation approval per phone can be active. Cancel it or wait for expiry before approving another.");
        if(canInstall && !v.apkApproval){
          const pair=el(b,"details");
          const pending=v.platformApproval;
          const phone=v.child+" · "+id.slice(-8);
          const request={device:id,expectedRevision:d.revision};
          const describe=item=>["Target version code "+item.version,"Agent SHA-256 · "+item.agentSha256,
            "Launcher SHA-256 · "+item.launcherSha256,"Signing certificate SHA-256 · "+item.signer];
          el(pair,"summary",pending?"Kids Phone update · review or cancel":"Update agent and launcher together");
          el(pair,"p","Phone · "+phone+" · "+observed);
          el(pair,"small","Approval lasts 15 minutes. The parent must sync this phone, unlock a parent session and select both APKs on the phone. After installation, sync again and check both reported version codes.");
          if(pending){
            for(const line of describe(pending))el(pair,"p",line);
            el(pair,"p","Approval expires "+new Date(pending.until*1000).toLocaleString()+". Refresh after expiry or cancel before approving a different pair.");
            el(pair,"small","Cancel before submission. Cancellation cannot stop an installation already submitted to Android.");
            btn(pair,"Cancel paired update",async()=>{
              if(confirm("Cancel the paired update to version "+pending.version+" for "+phone+"?"))
                await save("platform_approval",{...request,cancel:true,id:pending.id});
            });
          }else if(v.status?.pairedUpdates===false){
            el(pair,"p","This phone cannot submit paired updates. Android 12 and 12L require Device Owner for this workflow. Keep both apps on the same verified build.");
          }else if(v.status?.pairedUpdates!==true || !versionCode(agent)||!versionCode(launcher)){
            el(pair,"p","Sync the phone to report both installed version codes and paired update support. Older agents may need a manual upgrade.");
          }else{
            el(pair,"small","Choose the local JSON update descriptor from a trusted build. The file stays in this browser. Approval sends the version and three SHA-256 values for this phone. Never select a key or credentials file.");
            const file=field(pair,"Paired update descriptor (JSON)","","file");
            file.accept=".json,application/json";
            const error=el(pair,"p");
            error.setAttribute("role","alert");
            const review=el(pair,"div");
            review.setAttribute("aria-live","polite");
            let selection=0;
            file.onchange=async()=>{
              const generation=++selection;
              review.replaceChildren();
              error.textContent="";
              const selected=file.files?.[0];
              if(!selected)return;
              try{
                if(selected.size>4096)throw Error();
                const raw=await selected.text();
                if(generation!==selection)return;
                const item=JSON.parse(raw);
                const digests=["agentSha256","launcherSha256","signer"];
                // Only four flat scalar fields are valid. Reject duplicate keys and rounded numeric literals.
                if(!item||Object.keys(item).length!==4||raw.split(":").length!==5||
                    !versionCode(item.version)||!/"version"\s*:\s*[1-9][0-9]*\s*[,}]/.test(raw)||
                    !digests.every(k=>typeof item[k]==="string"&&/^[a-f0-9]{64}$/.test(item[k]))||
                    item.agentSha256===item.launcherSha256)throw Error();
                if(item.version<=Math.max(agent,launcher)){
                  error.textContent="Choose a version newer than both installed apps.";
                  return;
                }
                const lines=describe(item);
                for(const line of lines)el(review,"p",line);
                el(review,"small","Independently verify both file hashes and the signing certificate against your trusted release records before approving.");
                btn(review,"Approve paired update",async()=>{
                  if(generation!==selection||!root.contains(review))return;
                  const message=["Approve both APKs for "+phone+"?",observed,...lines,
                    "Confirm that you verified both files and their signer."];
                  if(!confirm(message.join("\n")))return;
                  file.disabled=true;
                  try{await save("platform_approval",{...request,...item})}
                  finally{file.disabled=false}
                });
              }catch{
                if(generation===selection)error.textContent="Invalid update descriptor. Choose JSON up to 4 KiB with a version from 1 to 2100000000, distinct agentSha256 and launcherSha256 values, and signer. Each digest must have 64 lowercase hexadecimal characters.";
              }
            };
          }
        }
        if(canInstall && !v.platformApproval){
          const handoffId=pkg=>Object.entries(d.requests||{}).find(([,r])=>
              r.kind==="install" && r.state==="approved" && r.device===id && r.package===pkg &&
              r.revision===d.revision && Number.isInteger(r.minutes) && r.minutes>=1 && r.minutes<=60 &&
              Number.isInteger(r.until) && r.until*1000>Date.now())?.[0];
          const eligibleNow=pkg=>installable(v,pkg) && (v.requestedApps[pkg]==="hide" ||
            (v.requestedApps[pkg]==="install" && can("unlock") && v.freshness==="recent" &&
              v.status?.revision===d.revision && v.status.installRequests===true &&
              v.status.apps?.[pkg]==="missing" && !!handoffId(pkg)));
          const eligible=Object.keys(v.requestedApps||{}).filter(eligibleNow).sort();
          const approval=v.apkApproval;
          const area=el(b,"details");
          el(area,"summary",approval?"Local APK approval · review or cancel":"Approve a local APK");
          el(area,"small","Approval lasts up to 15 minutes and does not transfer the APK. For Request installation it expires no later than the handoff. Sync this phone, unlock a parent session and select the file on the phone. The shortcut stays hidden in kids mode. Submission consumes the approval even if installation fails. Installation is pending until Android confirms it.");
          const target=v.child+" · "+id.slice(-8);
          const args={device:id,expectedRevision:d.revision};
          if(approval){
            el(area,"p",approval.package+" · version code "+approval.version);
            el(area,"small","File SHA-256 · "+approval.sha256);
            el(area,"small","Signing certificate SHA-256 · "+approval.signer);
            el(area,"p","Expires "+new Date(approval.until*1000).toLocaleString()+". Refresh after expiry or cancel before replacing this approval.");
            el(area,"small","Cancel before submission. Cancellation cannot stop a submitted installation or undo a completed one.");
            btn(area,"Cancel APK approval",async()=>{
              if(confirm("Cancel approval for "+approval.package+" on "+target+"? Cancellation is only possible before submission."))
                await save("apk_approval",{...args,cancel:true,id:approval.id});
            });
          }else if(!eligible.length){
            el(area,"small","Use an eligible hidden app. For Request installation, first approve a current handoff for this phone.");
          }else{
            el(area,"p","Verify the source independently. Obtain the exact version code, APK file hash and signing certificate fingerprint from a trusted publisher through a separate channel.");
            const group=el(area,"fieldset");
            group.style.minWidth="0";
            el(group,"legend","Approval for "+target);
            const pkg=select(group,"Hidden app",Object.fromEntries([["","Choose an app"],...eligible.map(x=>[x,x])]),"");
            pkg.required=true;
            const version=field(group,"Android version code");
            version.inputMode="numeric";
            version.required=true;
            version.pattern="[1-9][0-9]*";
            const file=field(group,"APK file SHA-256");
            const cert=field(group,"Signing certificate SHA-256");
            for(const input of [file,cert]){
              input.required=true;
              input.autocomplete="off";
              input.spellcheck=false;
              input.pattern="[0-9a-f]{64}";
            }
            el(group,"small","Use 64 lowercase hexadecimal characters for each SHA-256 value, without spaces or colons.");
            const warning=el(group,"p");
            warning.setAttribute("role","alert");
            btn(group,"Approve APK for up to 15 minutes",async()=>{
              warning.textContent="";
              const code=Number(version.value);
              version.setCustomValidity(Number.isSafeInteger(code)&&code>0?"":"Enter a positive whole number up to "+Number.MAX_SAFE_INTEGER+".");
              for(const input of [pkg,version,file,cert]){
                if(!input.reportValidity()){
                  warning.textContent=input.parentElement.firstChild.textContent.trim()+" · "+input.validationMessage;
                  input.focus();
                  return;
                }
              }
              if(!eligible.includes(pkg.value) || !eligibleNow(pkg.value)){
                warning.textContent="Approval is no longer available. Refresh and review this phone.";
                return;
              }
              const review=["Approve this APK for up to 15 minutes on "+target+"?",pkg.value+" · version code "+code,
                "File SHA-256 · "+file.value,"Signing certificate SHA-256 · "+cert.value,
                "Confirm that you verified both fingerprints independently."];
              const selection={...args,package:pkg.value,version:code,sha256:file.value,signer:cert.value};
              if(v.requestedApps[pkg.value]==="install")selection.expectedHandoff=handoffId(pkg.value);
              if(confirm(review.join("\n")))await save("apk_approval",selection);
            });
          }
        }
        if(v.confirmed && can("location")){
          const health=v.companionHealth;
          if(health){
            const count=health.sensors.filter(s=>s.status==="recent").length;
            el(b,"p","Companion tracker · "+health.tracker.status+" · recent sensors "+count+" of "+health.sensors.length);
            if(health.tracker.last)el(b,"small","Tracker last reported "+new Date(health.tracker.last*1000).toLocaleString());
          }else el(b,"p","Companion tracker · unlinked");
          if(v.trackerRestricted)el(b,"small","Changing this link requires Home Assistant access to the linked tracker.");
          if(can("devices")&&!v.trackerRestricted){
            const choices={"":"No linked tracker"};
            for(const key of d.trackers||[])choices[key]=key;
            const tracker=select(b,"Companion device",choices,v.companion||"");
            btn(b,"Save tracker link",()=>save("companion",{device:id,tracker:tracker.value}));
          }
        }
        if(enroll&&!v.confirmed&&!d.children[v.child]?.zoneRestricted&&!d.children[v.child]?.zoneMissing){
          const form=el(b,"div");
          confirmations.set(id,form);
          el(form,"p","Enter the 8 digits under Pairing code on the phone. Keep the app open.");
          const entry=field(form,"Confirmation code","", "password");
          entry.autocomplete="one-time-code";
          entry.inputMode="numeric";
          entry.onkeydown=event=>{if(event.key==="Enter")form.querySelector("button").click()};
          entry.spellcheck=false;
          entry.autocapitalize="none";
          const message=el(form,"p","");
          message.setAttribute("role","alert");
          btn(form,"Confirm phone",async()=>{
            const confirmation=entry.value.replace(/\s/g,"");
            if(!/^[0-9]{8}$/.test(confirmation)){
              message.textContent="Enter all 8 digits from the phone. No attempt was used.";
              entry.focus();
              return;
            }
            entry.value="";
            message.textContent="";
            const result=await call("confirm",{device:id,confirmation,reportAttempts:true});
            if(result?.ok===false && result.remaining!==0){
              message.textContent="Code did not match. Check the latest code on this phone."+
                (result.remaining===1?" One attempt left.":result.remaining===2?" Two attempts left.":"");
              entry.focus();
              return;
            }
            if(result?.ok!==true && result?.ok!==false)throw Error();
            await this.refresh();
            const confirmed=result.ok===true;
            const notice=el(root.querySelector("main"),"p",confirmed?
              "Phone confirmed. Keep Kids Phone Agent open until it says Phone connected. Older versions need Sync now.":
              "Pairing stopped after three incorrect codes. Restart pairing on the phone and generate a new QR.");
            notice.setAttribute("role",confirmed?"status":"alert");
            root.querySelector("#error").after(notice);
          });
        }
        if(can("devices"))btn(b,"Revoke access",()=>confirm("Disconnect this phone? Local restrictions will remain.")&&save("revoke",{device:id}));
      }
      if(d.events?.length){
        const history=el(main,"details");
        el(history,"summary","Administrative history · latest 50 changes");
        for(const event of [...d.events].reverse())el(history,"p",
          new Date(event.at*1000).toLocaleString()+" · "+event.operation+" · user "+event.actor.slice(-8));
      }
      const scheduleLabel=(request,child)=>{
        if(!child || request.revision!==d.revision)return;
        const profile=d.profiles[child.profile];
        if(!profile)return;
        const settings={...profile,...child.overrides};
        if(request.scope==="early")
          return "Before opening · weekdays until "+settings.weekdayStart+" · weekends until "+settings.weekendStart;
        if(request.scope==="late")return "Bedtime · from "+settings.end+" until midnight";
        const match=/^break:([0-9]|1[0-3])$/.exec(request.scope);
        const rule=match && settings.breaks?.[+match[1]];
        if(!rule)return;
        const days=["Mon","Tue","Wed","Thu","Fri","Sat","Sun"];
        return "Weekly break "+(+match[1]+1)+" · "+rule.days.map(day=>days[day-1]).join(", ")+" · "+rule.start+"–"+rule.end;
      };
      let parentArea;
      if(can("unlock") && d.parentRequests){
        parentArea=el(main,"section");
        const entries=new Map();
        this.updateParentRequests=rows=>{
          for(const [id,entry] of entries){
            if(!Object.hasOwn(rows,id) || JSON.stringify(rows[id])!==entry.signature){
              entry.card.remove();
              entries.delete(id);
            }
          }
          for(const [id,r] of Object.entries(rows)){
            if(entries.has(id))continue;
            const card=el(parentArea,"article");
            entries.set(id,{card,signature:JSON.stringify(r)});
            const target=r.child+" · Phone "+r.device.slice(-6);
            const deadline=new Date(r.until*1000).toLocaleTimeString();
            const fields={id,device:r.device,child:r.child,until:r.until};
            if(r.state==="approved"){
              el(card,"strong",target+" · Parent mode approved for "+r.minutes+" min");
              el(card,"p","Tap Check approval on the phone by "+deadline+". Withdrawing stops future checks. It cannot close a session or recall an approval already sent.");
              btn(card,"Withdraw approval",()=>confirm("Withdraw parent approval for "+target+"? Check the phone and return to kids mode if needed.") &&
                save("withdraw_unlock",{...fields,minutes:r.minutes}));
            }else{
              el(card,"strong",target+" requests parent access");
              el(card,"small","Only approve while holding this phone. Decide by "+deadline+".");
              const m=field(card,"Minutes",Math.min(15,r.minutes),"number");
              m.required=true;m.min=1;m.max=r.minutes;
              btn(card,"Approve",()=>m.reportValidity()&&save("decision",{...fields,minutes:+m.value,approve:true}));
              btn(card,"Decline",()=>save("decision",{...fields,approve:false}));
            }
          }
          parentArea.hidden=!entries.size;
        };
        this.updateParentRequests(d.parentRequests);
      }
      const beforeRequests=main.children.length;
      for(const [id,r] of Object.entries(d.requests||{})){
        if(r.kind==="install"){
          if(!["manage","profiles","unlock","updates","devices"].every(can) ||
              !["pending","approved"].includes(r.state))continue;
          const phone=d.devices[r.device];
          if(!phone?.confirmed || !d.children[phone.child])continue;
          const approved=r.state==="approved";
          const b=block(phone.child+(approved?" · Installation handoff · ":" requests installation · ")+r.device.slice(-8));
          if(r.revision!==d.revision || !installable(phone,r.package) || phone.requestedApps?.[r.package]!=="install" ||
              !Object.keys(phone.requestedApps).sort().slice(0,40).includes(r.package) ||
              !Number.isInteger(r.minutes) || r.minutes<1 || r.minutes>60){
            el(b,"p","The installation request could not be verified. Refresh and ask for a new request.");
            continue;
          }
          el(b,"strong",r.package);
          const report=phone.status;
          const observed=report?.revision===d.revision && report.installRequests===true && phone.freshness==="recent"
            ?report.apps?.[r.package]:null;
          el(b,"small","Last phone report · "+(observed==="missing"?"Missing":observed==="hidden"?"Present and hidden":observed||"Unknown. Sync the phone and refresh."));
          el(b,"small","Approval starts a parent handoff on this phone. It does not install the app, authorize an APK or allow the child to open the app.");
          if(approved){
            if(!Number.isInteger(r.until) || r.until*1000<=Date.now()){
              el(b,"small","Handoff expired. Refresh to check the latest report.");
              continue;
            }
            el(b,"p","Handoff ends "+new Date(r.until*1000).toLocaleString()+". Sync the phone and unlock parent mode.");
            if(observed==="missing")
              el(b,"small","Verify the publisher in Google Play under Manage configured apps, or separately approve the exact file under Approve a local APK. Sync after installation and refresh to check the phone report.");
            else if(observed==="hidden")
              el(b,"small","The app remains hidden in kids mode. Any change to child access requires a separate app rule.");
            else el(b,"small","Check the app on the phone. Return to kids mode and sync to verify its visibility.");
            continue;
          }
          el(b,"small","Decide by "+new Date(r.until*1000).toLocaleString());
          if(observed==="missing"){
            const minutes=field(b,"Handoff minutes",r.minutes,"number");
            minutes.required=true;minutes.min=1;minutes.max=r.minutes;
            btn(b,"Approve installation handoff",()=>minutes.reportValidity()&&save("decision",{id,minutes:+minutes.value,approve:true}));
          }else el(b,"small","Approval requires a current phone report showing this app as missing.");
          btn(b,"Decline installation request",()=>save("decision",{id,approve:false}));
          continue;
        }
        if(r.state!=="pending" || (parentArea && r.kind==="unlock"))continue;
        if(r.kind==="app"){
          if(!["manage","profiles","unlock"].every(can))continue;
          const phone=d.devices[r.device];
          if(!phone?.confirmed || !d.children[phone.child])continue;
          const b=block(phone.child+" requests temporary app access · "+r.device.slice(-8));
          if(r.revision!==d.revision || !validPackage(r.package) || phone.requestedApps?.[r.package]!=="ask" ||
              !Number.isInteger(r.minutes) || r.minutes<1 || r.minutes>60){
            el(b,"p","The app request could not be verified. Refresh and ask for a new request.");
            continue;
          }
          el(b,"strong",r.package);
          el(b,"small","Verify this Android package before approving. Access applies only to this phone. The timer starts on approval and ends by local midnight. The phone must sync to receive approval. Schedules and school restrictions still apply. This does not install an app or grant permanent access.");
          el(b,"small","Decide by "+new Date(r.until*1000).toLocaleString());
          const minutes=field(b,"App minutes",r.minutes,"number");
          minutes.required=true;minutes.min=1;minutes.max=r.minutes;
          btn(b,"Approve temporary app access",()=>minutes.reportValidity()&&save("decision",{id,minutes:+minutes.value,approve:true}));
          btn(b,"Decline app request",()=>save("decision",{id,approve:false}));
          continue;
        }
        if(r.kind==="contact"){
          if(!["manage","profiles","unlock","contacts"].every(can))continue;
          const phone=d.devices[r.device];
          if(!phone?.confirmed || !d.children[phone.child])continue;
          const child=d.children[phone.child];
          if((phone.textingMode??child.overrides?.texting??d.profiles?.[child.profile]?.texting??"approved")!=="approved")continue;
          const b=block(phone.child+" requests temporary texting · "+r.device.slice(-8));
          if(r.revision!==d.revision || typeof r.number!=="string" || !/^\+[1-9][0-9]{7,14}$/.test(r.number) ||
              !Number.isInteger(r.minutes) || r.minutes<1 || r.minutes>60){
            el(b,"p","The contact request could not be verified. Refresh and ask for a new request.");
            continue;
          }
          el(b,"p","Verify this number before allowing texts in both directions.");
          const number=el(b,"strong",r.number);
          number.dir="ltr";
          el(b,"small","Only this phone gets temporary access. Earlier messages stay hidden. The timer starts on approval and ends by local midnight, even offline. The phone must sync to receive approval. Permanent contact lists stay unchanged.");
          el(b,"small","Decide by "+new Date(r.until*1000).toLocaleString());
          const minutes=field(b,"Contact minutes",r.minutes,"number");
          minutes.required=true;minutes.min=1;minutes.max=r.minutes;
          btn(b,"Approve temporary texting",()=>minutes.reportValidity()&&save("decision",{id,minutes:+minutes.value,approve:true}));
          btn(b,"Decline contact request",()=>save("decision",{id,approve:false}));
          continue;
        }
        if(r.kind==="schedule"){
          if(!["manage","profiles","unlock"].every(can))continue;
          const phone=d.devices[r.device];
          if(!phone?.confirmed)continue;
          const b=block(phone.child+" requests a schedule exception · "+r.device.slice(-8));
          const label=scheduleLabel(r,d.children[phone.child]);
          if(!label || !Number.isInteger(r.minutes) || r.minutes<1 || r.minutes>60){
            el(b,"p","The schedule could not be verified. Refresh and ask for a new request.");
            continue;
          }
          el(b,"p",label+" · phone local time");
          el(b,"small","Approval applies only to the current interval on this phone. School restrictions and all other breaks still apply. The timer starts on approval and stops no later than the end of the interval. The phone must sync to receive the exception. A policy change cancels it on sync. Offline, it expires locally.");
          el(b,"small","Decide by "+new Date(r.until*1000).toLocaleString());
          const minutes=field(b,"Exception minutes",r.minutes,"number");
          minutes.required=true;minutes.min=1;minutes.max=r.minutes;
          btn(b,"Approve exception",()=>minutes.reportValidity()&&save("decision",{id,minutes:+minutes.value,approve:true}));
          btn(b,"Decline exception",()=>save("decision",{id,approve:false}));
          continue;
        }
        const time=r.kind==="time";
        if(time && !screenTime)continue;
        if(!can("unlock") || (time && !can("manage")) || (!time && r.kind!=="unlock"))continue;
        const b=block(d.devices[r.device].child+(time?" requests extra time":" requests parent access"));
        el(b,"small",(time?"Shared daily allowance only. School, bedtime and app limits still apply. ":"Allows temporary access outside kids mode. ")+"Decide by "+new Date(r.until*1000).toLocaleTimeString());
        const m=field(b,"Minutes",r.minutes,"number");
        m.required=true;m.min=1;m.max=r.minutes;
        btn(b,"Approve",()=>m.reportValidity()&&save("decision",{id,minutes:+m.value,approve:true}));
        btn(b,"Decline",()=>save("decision",{id,approve:false}));
      }
      const requests=Array.from(main.children).slice(beforeRequests);
      const parse=v=>v.split(",").map(x=>x.trim()).filter(Boolean);
      if(can("contacts")){
        const b=familyPanel=block("Family contacts");
        b.classList.add("directory");
        const children=Object.keys(d.children);
        if(d.directory && children.length){
          const {groups}=d.directory;
          const entries=[...d.directory.entries];
          for(const [owner,numbers] of [[null,d.family],...children.map(k=>[k,d.children[k].numbers])]){
            for(const number of numbers){
              if(!entries.some(c=>c.number===number && c.child===owner))
                entries.push({existing:true,number,child:owner,name:"",address:"",memberships:{}});
            }
          }
          let pending=Object.entries(d.suggestions||{});
          let editingContact=false;
          const header=el(b,"div");header.className="directoryTitle";
          const title=el(header,"h2","Contacts");
          const child=select(b,"Viewing contacts for",Object.fromEntries(children.map(k=>[k,k])),
            children.includes(this.directoryChild)?this.directoryChild:pending[0]?.[1].child||children[0]);
          child.parentElement.className="childSelect";
          const switcher=el(b,"div");switcher.className="switcher";
          const delivery=el(b,"div");
          delivery.className="contactReports";
          delivery.setAttribute("role","status");
          delivery.setAttribute("aria-live","polite");
          let reports=d.contactReports||[], reportRevision=d.revision;
          const renderReports=()=>{
            const phones=reports.filter(v=>this.directoryPage==="familyBook" || v.child===child.value);
            const waiting=phones.filter(v=>v.receipt!=="current");
            const area=document.createDocumentFragment();
            if(reportRevision!==d.revision){
              el(area,"p","Settings changed elsewhere. Save a copy of any draft and refresh before checking phone reports.");
            }else if(waiting.length){
              el(area,"strong","Waiting for "+waiting.length+(waiting.length===1?" phone":" phones"));
              const labels={missing:"No settings report yet",pending:"Still reporting earlier settings",
                stale:"No recent settings report",hold:"Recovery required"};
              for(const v of waiting)el(area,"p",v.child+" · "+v.suffix+" · "+(labels[v.receipt]||"Receipt unconfirmed"));
              el(area,"small","A phone may still use earlier texting rules. Open Kids Phone with an internet connection to check for updates.");
            }else if(phones.length){
              el(area,"small",phones.length===1?"Phone reported the latest settings.":"All "+phones.length+" phones reported the latest settings.");
            }
            delivery.hidden=!area.childNodes.length;
            if(delivery.textContent!==area.textContent)delivery.replaceChildren(area);
          };
          this.updateContactReports=(next,revision)=>{
            reports=next;
            reportRevision=revision;
            renderReports();
          };
          const stage=el(b,"div");stage.className="stage";
          const quick=(where,text,fn,style="quiet")=>{
            btn(where,text,fn);
            const control=where.lastElementChild;
            control.className=style;
            if(style==="add")control.setAttribute("aria-label",text);
            return control;
          };
          const pick=(where,text,fn,on)=>{
            const node=quick(where,text,fn,"chip");
            node.setAttribute("aria-pressed",String(on));
            return node;
          };
          const face=(where,name,index)=>{
            const icon=el(where,"span",name.trim().split(/\s+/).slice(0,2).map(w=>Array.from(w)[0]).join("").toUpperCase()||"+");
            icon.className="avatar tone"+index%4;
            icon.setAttribute("aria-hidden","true");
          };
          const people=()=>entries.filter(c=>c.child===null||c.child===child.value);
          const phone=KidsPanel.phoneTools??=phoneTools();
          const known=d.directory.country;
          const countries=phone.getCountries();
          const regionNames=new Intl.DisplayNames(["en"],{type:"region"});
          const labelFor=k=>regionNames.of(k)+" (+"+phone.getCountryCallingCode(k)+")";
          const configured=this.h.config?.country?.toUpperCase();
          const parsed=new Map(entries.map(c=>[c.number,phone.parsePhoneNumberFromString(c.number)]));
          const votes=[...parsed.values()].map(n=>n?.country).filter(Boolean);
          const totals=new Map();
          for(const k of votes)totals.set(k,(totals.get(k)||0)+1);
          const majority=[...totals].find(([,n])=>n>votes.length/2)?.[0];
          const home=known||(countries.includes(configured)?configured:majority);
          const normalize=raw=>{
            const text=raw.trim().replace(/^00[ .-]*(?=[1-9])/,"+");
            if(!/^\+?[\d ().-]+$/.test(text))return "";
            const value=phone.parsePhoneNumberFromString(text,{defaultCountry:home,extract:false});
            return value?.isPossible()?value.number:"";
          };
          const display=raw=>{
            const n=parsed.get(raw)||phone.parsePhoneNumberFromString(raw);
            return n?.formatInternational()||raw;
          };
          const requestsFor=k=>pending.filter(([,c])=>c.child===k);
          const renderChild=()=>{
            this.directoryChild=child.value;
            renderReports();
            switcher.replaceChildren();
            const shared=this.directoryPage==="familyBook";
            if(this.directoryPage!=="policies"){
              const list=pick(switcher,"Family list",()=>go("familyBook"),shared);
              el(list,"span",d.family.length).className="count";
            }
            children.forEach((k,i)=>{
              const node=pick(switcher,k,()=>{
                if((!shared&&k===child.value)||!discardDraft())return;
                child.value=k;
                if(this.directoryPage==="policies")this.bookPage="book";
                openDirectory(shared?"book":this.directoryPage);
              },!shared&&child.value===k);
              face(node,k,i);node.prepend(node.lastElementChild);
              if(requestsFor(k).length)el(node,"span",requestsFor(k).length).className="count";
            });
          };
          const go=page=>{if(discardDraft())openDirectory(page)};
          const start=(page,label)=>{
            editingContact=false;
            this.directoryPage=page;
            if(page!=="policies")this.bookPage=page;
            discardDraft=()=>true;
            renderChild();
            title.textContent=label;
            header.querySelector("button")?.remove();
            stage.replaceChildren();
            b.classList.toggle("policyView",page==="policies");
            for(const tab of main.querySelectorAll(".primaryNav button"))
              tab.setAttribute("aria-pressed",String(tab.dataset.page===(page==="policies"?"policies":"contacts")));
          };
          const commit=args=>{
            if(args.action==="save"){
              this.bookPage=this.directoryPage=args.family?"familyBook":"book";
              if(home&&!known)args.country=home;
            }
            return save("directory",{...args,expectedRevision:d.revision,child:child.value});
          };
          const policies=()=>{
            start("policies","Policies");
            const who=child.value, info=d.children[who], plan=info.textPlan;
            const fallback={name:"Everyday",days:"daily",start:"",end:"",zone:"",send:"all",receive:"all"};
            const rules=JSON.parse(JSON.stringify(plan?.rules||[fallback]));
            const contacts=entries.filter(c=>c.child===null || c.child===who);
            const days={daily:"Every day",weekdays:"Weekdays",weekends:"Weekends",1:"Monday",2:"Tuesday",3:"Wednesday",4:"Thursday",5:"Friday",6:"Saturday",7:"Sunday"};
            const zones=Object.fromEntries([["","Anywhere"],...info.textZones.map(z=>[z,z])]);
            const commitPlan=extra=>save("text_plan",{child:who,expectedRevision:d.revision,...extra});
            const allowed=(a,c)=>a==="all"||a.numbers.includes(c.number)||
              (c.memberships[who]||[]).some(g=>a.groups.includes(g));
            const audience=a=>a==="all"?"All approved contacts":
              [...a.groups,...a.numbers.map(n=>contacts.find(c=>c.number===n)?.name||n)].join(", ")||"Nobody";
            const controls=parent=>{const row=el(parent,"div");row.className="tools";return row};
            const phones=Object.values(d.devices).filter(v=>v.child===who&&v.confirmed);
            const panel=el(stage,"div");panel.className="sheet";
            el(panel,"h3","Texting policies for "+who);
            el(panel,"small","One policy applies at a time. The first match wins.");
            for(const phone of phones){
              const ready=phone.status?.textPlans===true;
              const synced=phone.freshness==="recent" && phone.status?.revision===d.revision;
              const status=el(panel,"span",!ready?"Update both apps and sync":synced?"✓ Settings synced":"Waiting for sync");
              status.className=ready&&synced?"badge":"badge attention";
              if(phone.status?.sms===false)el(panel,"small","Kids Phone must be the default SMS app to filter messages.");
            }
            const tips=el(stage,"details");
            el(tips,"summary","How texting and location work");
            el(tips,"p","Profile restrictions still apply. Older apps lose kids-mode texting. Location rules need background location and a saved zone. An uncertain location falls back to schedules.");
            const cap=info.overrides?.texting??d.profiles?.[info.profile]?.texting??"approved";
            if(cap!=="approved")el(panel,"small",cap==="receive"?"Profile limit · Receive only":"Profile limit · Texting off");
            const initial=JSON.stringify(rules);
            let editing=false;
            const dirty=()=>initial!==JSON.stringify(rules);
            discardDraft=()=>!(editing||dirty())||confirm("Leave without saving your policy changes?");
            const sample={day:String(new Date().getDay()||7),time:new Date().toTimeString().slice(0,5),place:""};
            const area=el(panel,"div");
            const form=i=>{
              editing=true;
              header.querySelector("button")?.remove();
              const isNew=i===-1, last=i===rules.length-1;
              const r=rules[i]||{...fallback,name:"",days:"weekdays",start:"08:00",end:"15:00",
                send:{groups:["Parents"],numbers:[]},receive:{groups:["Parents","Friends"],numbers:[]}};
              area.replaceChildren();
              el(area,"h3",isNew?"New texting policy":"Edit "+r.name);
              const name=field(area,"Policy name",r.name);name.maxLength=40;
              let day,start,end,zone,full;
              if(!last){
                const when=el(area,"div");when.className="grid times";
                day=select(when,"Days",days,r.days);
                full=field(when,"All day","","checkbox");full.checked=!r.start;
                start=field(when,"From",r.start||"08:00","time");
                end=field(when,"Until",r.end||"15:00","time");
                full.onchange=()=>{start.disabled=end.disabled=full.checked};full.onchange();
                zone=select(when,"Location",zones,r.zone);
                if(!info.textZones.length)el(area,"small","To use a location, add a Home Assistant zone to this child’s profile first.");
                if(!Object.hasOwn(zones,r.zone))el(area,"p","The previous zone is unavailable. Choose a location before saving.");
              }
              const directions=el(area,"div");directions.className="grid directions";
              const direction=(key,title)=>{
                const column=el(directions,"div");
                const a=r[key],mode=select(column,title,{all:"All approved contacts",some:"Groups and people",none:"Nobody"},
                  a==="all"?"all":a.groups.length||a.numbers.length?"some":"none");
                const choices=el(column,"div");
                const labels=el(choices,"div");labels.className="days";
                const groupBoxes=groups.map(g=>{
                  const input=field(labels,g,"","checkbox");input.checked=a.groups?.includes(g)||false;return input;
                });
                const individual=el(choices,"details");el(individual,"summary","Individual contacts");
                const boxes=contacts.map(c=>{
                  const input=field(individual,c.name||c.number,"","checkbox");input.checked=a.numbers?.includes(c.number)||false;return input;
                });
                const preview=el(column,"small");
                const read=()=>mode.value==="all"?"all":{
                  groups:groups.filter((_,j)=>mode.value==="some"&&groupBoxes[j].checked),
                  numbers:contacts.filter((_,j)=>mode.value==="some"&&boxes[j].checked).map(c=>c.number)
                };
                const update=()=>{
                  choices.hidden=mode.value!=="some";
                  preview.textContent="When active · "+(contacts.filter(c=>allowed(read(),c)).map(c=>c.name||c.number).join(", ")||"Nobody");
                };
                mode.onchange=choices.onchange=update;update();
                return read;
              };
              const send=direction("send","Who can "+who+" text?");
              const receive=direction("receive","Who can text "+who+"?");
              const error=el(area,"p");error.setAttribute("role","alert");
              el(area,"small","Review the order and preview permissions next. Save the list to apply it.");
              btn(area,"Use in preview",()=>{
                const next={...fallback,name:name.value.trim(),send:send(),receive:receive()};
                if(!next.name || rules.some((x,j)=>i!==j && x.name.toLowerCase()===next.name.toLowerCase())){
                  error.textContent="Choose a unique policy name.";return;
                }
                if(!last){
                  Object.assign(next,{days:day.value,start:full.checked?"":start.value,end:full.checked?"":end.value,zone:zone.value});
                  if(zone.selectedIndex<0 || (!full.checked&&(!start.value||!end.value||start.value===end.value)) ||
                    (full.checked&&day.value==="daily"&&!zone.value)){
                    error.textContent="Choose a schedule or location. Edit the last policy for everyday access.";return;
                  }
                }
                const rank=x=>(x.zone?2:0)+(x.start||x.days!=="daily"?1:0);
                if(isNew)rules.splice(rules.findIndex(x=>rank(x)<rank(next)),0,next);
                else rules[i]=next;
                order();
                area.querySelector(".preview").scrollIntoView?.({block:"nearest"});
              });
              quick(area,"Cancel edit",order);
              name.focus();
            };
            const order=()=>{
              area.replaceChildren();
              editing=false;
              header.querySelector("button")?.remove();
              if(rules.length<12)quick(header,"New texting policy",()=>form(-1),"add");
              const live=el(area,"div");live.className="grid preview";
              el(live,"h4","Preview a day").className="full";
              const weekday=select(live,"Preview day",Object.fromEntries(Object.entries(days).filter(([k])=>k.length===1)),sample.day);
              const time=field(live,"Preview time",sample.time,"time");
              const place=select(live,"Preview location",zones,sample.place);
              const summary=el(live,"div");summary.className="full result";summary.setAttribute("aria-live","polite");
              const cards=[];
              const simulate=()=>{
                Object.assign(sample,{day:weekday.value,time:time.value,place:place.value});
                summary.replaceChildren();
                for(const card of cards)card.classList.remove("winning");
                if(!time.value){el(summary,"span","Choose a preview time");return}
                const r=rules.find(x=>{
                  if(x.zone&&x.zone!==place.value)return false;
                  let d=+weekday.value,t=time.value;
                  if(x.start){
                    if(x.start<x.end){if(t<x.start||t>=x.end)return false}
                    else if(t<x.end)d=d===1?7:d-1;
                    else if(t<x.start)return false;
                  }
                  return ["daily",String(d),d>5?"weekends":"weekdays"].includes(x.days);
                });
                const names=a=>contacts.filter(c=>allowed(a,c)).map(c=>c.name||c.number).join(", ")||"Nobody";
                cards[rules.indexOf(r)].classList.add("winning");
                el(summary,"strong","Automatic · "+r.name);
                for(const [label,a] of [["Can text",r.send],["Can hear from",r.receive]]){
                  const side=el(summary,"div");
                  el(side,"b",label);
                  el(side,"div",cap==="off"||(cap==="receive"&&label==="Can text")?"Blocked by profile":names(a));
                }
              };
              live.oninput=live.onchange=simulate;
              el(area,"h4","Priority order");
              rules.forEach((r,i)=>{
                const box=el(area,"div");box.className="ruleCard";cards.push(box);
                const last=i===rules.length-1;
                const title=el(box,"div");title.className="ruleTitle";
                el(title,"span",i+1).className="rank";
                const text=el(title,"div");
                el(text,"strong",r.name);
                el(text,"small",last?"Default · Always last":days[r.days]+" · "+(r.start?r.start+" – "+r.end:"All day")+" · "+(r.zone||"Anywhere"));
                quick(title,"Edit rule",()=>form(i));
                const pair=el(box,"div");pair.className="grid";
                for(const [label,a] of [["Send",r.send],["Receive",r.receive]]){
                  const col=el(pair,"div");el(col,"b",label);el(col,"div",audience(a));
                }
                const row=controls(box);
                const move=j=>{[rules[i],rules[j]]=[rules[j],rules[i]];order()};
                if(!last&&i)btn(row,"Move up",()=>move(i-1));
                if(i<rules.length-2)btn(row,"Move down",()=>move(i+1));
                if(!last)btn(row,"Remove rule",()=>{rules.splice(i,1);order()});
              });
              simulate();
              if(dirty()||!plan){
                el(area,"small",dirty()?"Preview only. Save to apply these changes.":"Everyday is the suggested starting policy.");
                el(area,"small","Saving turns off temporary contact requests for "+who+" and ends any override.");
                btn(area,"Save texting policies",()=>commitPlan({rules}));
                if(dirty())quick(area,"Discard changes",policies);
              }
              if(!this.contactsOpen)quick(area,"Back to contacts",()=>go("book"));
              if(plan && JSON.stringify(plan.rules)===JSON.stringify(rules)){
                const manual=el(area,"details");el(manual,"summary","Change temporarily");
                const choice=select(manual,"Use policy",Object.fromEntries(rules.map((x,i)=>[i,x.name])),"0");
                const minutes=select(manual,"Duration",{15:"15 minutes",30:"30 minutes",60:"1 hour",120:"2 hours"},"30");
                btn(manual,"Apply override",()=>commitPlan({index:+choice.value,minutes:+minutes.value}));
                if(plan.override?.until*1000>Date.now()){
                  manual.open=true;
                  el(manual,"p",rules[plan.override.index].name+" until "+new Date(plan.override.until*1000).toLocaleString());
                  btn(manual,"Return to automatic",()=>commitPlan({minutes:0}));
                }
              }
            };
            order();
          };
          const editor=(c={},request)=>{
            header.querySelector("button")?.remove();
            stage.replaceChildren();
            editingContact=true;
            const previous=this.directoryPage;
            const familyView=previous==="familyBook";
            let modified=false;
            discardDraft=()=>!modified||confirm("Leave without saving this contact?");
            const stageForm=el(stage,"div");stageForm.className="sheet";
            stageForm.oninput=()=>{modified=true};
            el(stageForm,"h3",request?"Review contact":c.id?"Edit contact":"Add contact");
            const fields=el(stageForm,"div");fields.className="grid fields";
            const name=field(fields,"Contact name",c.name);
            const number=field(fields,"Phone number",c.number?display(c.number):"","tel");
            number.placeholder=home?"Local number or +country code":"Include + and country code";
            const hint=el(stageForm,"small");
            const readNumber=()=>c.number&&number.value===display(c.number)?c.number:normalize(number.value);
            number.onblur=()=>{
              const value=readNumber();
              if(value)number.value=display(value);
            };
            number.readOnly=!!request||!!c.existing;
            const address=field(stageForm,"Postal address (optional)",c.address);
            name.maxLength=64; address.maxLength=160; number.maxLength=32;
            address.autocomplete="off";
            const options=el(stageForm,"div");
            const suggest=field(options,"Suggest addresses as I type","","checkbox");
            suggest.checked=true;
            el(options,"small","Suggestions send the address to Photon by komoot. Turn off for private entry.");
            stageForm.insertBefore(options,address.parentElement);
            const lookup=el(stageForm,"div");

            const credit=el(lookup,"a","© OpenStreetMap contributors");
            credit.href="https://www.openstreetmap.org/copyright";
            credit.target="_blank";credit.rel="noopener noreferrer";
            const matches=el(stageForm,"div");matches.setAttribute("aria-live","polite");
            matches.className="addressMatches";
            stageForm.insertBefore(matches,lookup);
            let sequence=0,debounce,active;
            const clearMatches=()=>{
              sequence++;
              clearTimeout(debounce);
              active?.abort();
              matches.replaceChildren();
            };
            address.oninput=e=>{
              clearMatches();
              if(suggest.checked && !e.isComposing && address.value.trim().length>=6)
                debounce=setTimeout(findAddress,850);
            };
            suggest.onchange=clearMatches;
            const navigate=e=>{
              const buttons=[...matches.querySelectorAll("button")];
              if(e.key==="Escape"){clearMatches();address.focus()}
              if(!buttons.length||!["ArrowDown","ArrowUp"].includes(e.key))return;
              e.preventDefault();
              const next=buttons.indexOf(e.target)+(e.key==="ArrowDown"?1:-1);
              (buttons[next]||address).focus();
            };
            address.onkeydown=matches.onkeydown=navigate;
            const findAddress=async()=>{
              if(!stage.contains(matches)||!this.root.contains(matches)||document.hidden)return;
              clearMatches();
              const ordinal={first:"1st",second:"2nd",third:"3rd",fourth:"4th",fifth:"5th",sixth:"6th",seventh:"7th",eighth:"8th",ninth:"9th",tenth:"10th"};
              const numericStreets=text=>text.replace(/\b(first|second|third|fourth|fifth|sixth|seventh|eighth|ninth|tenth)(?=\s+(?:ave(?:nue)?|st(?:reet)?|rd|road|dr(?:ive)?|blvd|boulevard)\b)/gi,
                word=>ordinal[word.toLowerCase()]);
              const query=numericStreets(address.value.trim());
              matches.replaceChildren();
              if(query.length<4){el(matches,"small","Enter a street and town first.");return}
              const token=++sequence;
              const controller=active=new AbortController();
              const timer=setTimeout(()=>controller.abort(),7000);
              el(matches,"small","Finding addresses…");
              try{
                const url=new URL("https://photon.komoot.io/api/");
                url.searchParams.set("q",query);url.searchParams.set("limit","5");
                const response=await fetch(url,{credentials:"omit",referrerPolicy:"no-referrer",
                  cache:"no-store",redirect:"error",signal:controller.signal});
                if(!response.ok)throw Error();
                const data=await response.json();
                if(token!==sequence||!stage.contains(matches))return;
                const choices=new Map();
                const house=query.match(/^(\d+[a-z]?(?:-\d+)?)\s+/i)?.[1];
                const unit=query.match(/(?:^|[ ,])((?:apt\.?|unit|suite|ste\.?|#)\s*[\w-]+)/i)?.[1];
                const words=text=>text.toLowerCase().replace(/[^\p{L}\p{N}]+/gu," ").trim().split(" ");
                const streetKey=house?words(query.slice(house.length)).find(w=>w.length>=3 &&
                  !["north","south","east","west","northeast","northwest","southeast","southwest"].includes(w)):null;
                for(const feature of data.features.slice(0,5)){
                  const a=feature?.properties;
                  if(!a)continue;
                  const part=v=>typeof v==="string"?v.replace(/\s+/g," ").trim():"";
                  const street=part(a.street)||(a.type==="street"?part(a.name):"");
                  if(!street)continue;
                  const returned=part(a.housenumber);
                  if(house && returned && house.toLowerCase()!==returned.toLowerCase())continue;
                  if(streetKey && !words(numericStreets(street)).some(w=>w.startsWith(streetKey)))continue;
                  const line=[returned||house,street,unit].filter(Boolean).join(" ");
                  const region=[part(a.state),part(a.postcode)].filter(Boolean).join(" ");
                  const value=[line,part(a.city)||part(a.district),region,part(a.country)].filter(Boolean).join(", ");
                  if(value.length<=address.maxLength)choices.set(value,Boolean(house&&!returned));
                }
                matches.replaceChildren();
                el(matches,"small",choices.size?"Choose a match, then check the house and unit number.":"No street matches. Add a town or enter the address manually.");
                for(const [value,partial] of choices)quick(matches,value+(partial?" · Street match only, check house number and ZIP":""),()=>{
                  clearMatches();
                  modified=true;
                  address.value=value;

                  address.focus();
                });
              }catch{
                if(token===sequence)matches.textContent="Address lookup unavailable. You can still save a typed address.";
              }finally{clearTimeout(timer)}
            };
            quick(lookup,"Find address",findAddress);
            const scope=select(stageForm,"Share name, number and address with",
              {child:child.value+" only",family:"Family list · All children"},familyView||c.child===null?"family":"child");
            scope.disabled=familyView||!!c.existing;
            if(!familyView)el(stageForm,"h4","Groups for "+child.value);
            const labels=el(stageForm,"div");labels.className="days";
            labels.hidden=familyView;
            const checks=groups.map(g=>{
              const box=field(labels,g,"","checkbox");
              box.checked=c.memberships?.[child.value]?.includes(g)||false;
              return box;
            });
            const effect=el(stageForm,"p");effect.className="preview";
            const preview=()=>{
              const names=scope.value==="family"?children:[child.value];
              effect.textContent="Approves this number for "+names.join(", ")+". Current texting settings still apply. "+
                (c.child===null && names.length===1?"Other children lose this shared contact. ":"")+
                (familyView?"Choose a child to manage their groups.":"Group changes apply only to "+child.value+".");
            };
            const access=el(stageForm,"div");
            const explain=()=>{
              preview();
              access.replaceChildren();
              const members=groups.filter((_,i)=>checks[i].checked);
              const value=readNumber();
              hint.textContent=(home?"Home country · "+labelFor(home)+". ":"Select a home country in Family list for local numbers. ")+
                (value?"Will save as "+display(value):"Use + for an international number.");
              if(familyView)return;
              for(const r of d.children[child.value].textPlan?.rules||[]){
                const reason=a=>a==="all"?"All approved":a.numbers.includes(value)?"Individual":
                  a.groups.filter(g=>members.includes(g)).join(", ")||"Blocked";
                el(access,"small",r.name+" · Send · "+reason(r.send)+" | Receive · "+reason(r.receive));
              }
            };
            name.focus();
            scope.onchange=labels.onchange=number.oninput=explain;explain();
            const error=el(stageForm,"p");error.setAttribute("role","alert");
            btn(stageForm,request?"Approve contact":"Save contact",()=>{
              const value=readNumber();
              if(!name.value.trim()||!/^\+[1-9][0-9]{7,14}$/.test(value)){
                error.textContent="Enter a name and a complete phone number. For international numbers, start with +.";return;
              }
              if(!c.existing && (value!==c.number || !c.id)){
                const targets=scope.value==="family"?children:[child.value];
                if(d.family.includes(value)||targets.some(k=>d.children[k].numbers.includes(value))){
                  error.textContent="Already approved. Edit the existing contact or check the number lists.";return;
                }
              }
              return commit({action:"save",id:c.id,existing:c.existing,request,name:name.value.trim(),number:value,
                address:address.value.trim(),family:scope.value==="family",groups:familyView&&value!==c.number?[]:groups.filter((_,i)=>checks[i].checked)});
            });
            quick(stageForm,"Cancel",()=>openDirectory(previous));
            if(c.id)quick(stageForm,"Remove contact",()=>{
              if(confirm("Remove this contact and its approval for "+(c.child??"all children")+"?"))
                return commit({action:"remove",id:c.id});
            });
          };
          const show=page=>{
            const who=child.value, waiting=requestsFor(who);
            start(page,"Contacts");
            quick(header,"Add contact",()=>editor(),"add");
            const tabs=el(stage,"div");tabs.className="bookTabs";
            const shared=page==="familyBook";
            tabs.hidden=shared;
            if(!shared)for(const [key,label] of [["book","Address book"],["requests","Requests ("+waiting.length+")"],["groups","Groups"]])
              pick(tabs,label,()=>go(key),page===key).dataset.tab=key;
            if(!shared&&d.children[who].textZones)quick(tabs,"Texting policies",()=>go("policies"),"policyLink");
            const body=el(stage,"div");body.className="sheet";
            const person=(target,c,index)=>{
              const line=el(target,"div");line.className="person";
              face(line,c.name||"",index);
              const info=el(line,"div");el(info,"strong",c.name||"Add a name");
              el(info,"div",display(c.number));
              if(c.address)el(info,"small",c.address);
              if(!shared)for(const g of c.memberships?.[who]||[])el(info,"span",g).className="badge";
              return line;
            };
            if(page==="requests"){
              el(body,"h3","Requests from "+who);
              if(!waiting.length)el(body,"p","All caught up. New contacts from "+who+" will appear here.");
              else el(body,"small","Pending contacts have no texting access. Check each number before approving.");
              waiting.forEach(([request,c],i)=>{
                const line=person(body,c,i);
                const actions=el(line,"div");actions.className="rowActions";
                btn(actions,"Review contact",()=>editor(c,request));
                quick(actions,"Decline",()=>commit({action:"decline",request}));
              });
            }else if(page==="groups"){
              el(body,"h3",who+"’s groups");
              el(body,"small","Group names are shared. Each child has their own members.");
              for(const group of groups){
                const members=people().filter(c=>c.memberships[who]?.includes(group));
                const line=el(body,"div");line.className="groupRow";
                const info=el(line,"div");el(info,"strong",group);
                el(info,"small",members.map(c=>c.name||c.number).join(", ")||"No members yet");
                quick(line,"Edit members",()=>{
                  body.replaceChildren();
                  el(body,"h3",group+" · "+who);
                  el(body,"small","Choose a contact to edit their groups.");
                  people().forEach((c,i)=>{
                    const row=person(body,c,i);
                    quick(row,"Edit contact",()=>editor(c));
                  });
                  if(!people().length)el(body,"p","Add a contact first.");
                  quick(body,"Back to groups",()=>go("groups"));
                });
              }
              const group=field(body,"New group name");group.maxLength=32;
              btn(body,"Create group",()=>group.value.trim()&&commit({action:"group",name:group.value.trim()}));
            }else{
              const contacts=shared?entries.filter(c=>c.child===null):people();
              el(body,"h3",shared?"Family list":who+"’s address book");
              el(body,"small",shared?"Every child inherits these contacts. Select a child to see their additions and manage groups.":
                who+" has "+d.children[who].numbers.length+" personal contacts plus "+d.family.length+" from the Family list. Add contact saves to "+who+" only by default.");
              if(shared){
                const settings=el(body,"details");
                el(settings,"summary",home?"Home country · "+labelFor(home)+(known?"":" · Suggested"):"Choose a home country");
                el(settings,"small","Used for local numbers. Saving a contact locks in the suggestion. Changing this later leaves saved numbers intact.");
                const list=countries.map(k=>[k,labelFor(k)]).sort((a,b)=>a[1].localeCompare(b[1]));
                const country=select(settings,"Family home country",Object.fromEntries([["","Choose a country"],...list]),home||"");
                const apply=quick(settings,"Save home country",()=>commit({action:"country",country:country.value}));
                country.onchange=()=>{apply.disabled=!country.value||country.value===known};country.onchange();
              }
              if(!contacts.length){
                const empty=el(body,"div");empty.className="empty";
                if(shared){
                  el(empty,"h3","Add your first family contact");
                  el(empty,"p","Use Add contact for people every child should have.");
                  return;
                }
                el(empty,"h3","Start your address book");
                el(empty,"p","Use Add contact to share a number with everyone or save it just for "+who+".");
                el(empty,"small","When "+who+" adds a friend on the phone, you can approve them in Requests.");
              }else{
                const search=field(body,"Find a contact","","search");search.placeholder="Name, number or address";
                const results=el(body,"div");
                const render=()=>{
                  results.replaceChildren();
                  for(const owner of shared?[null]:[who,null]){
                    const matches=contacts.filter(c=>c.child===owner&&
                      ([c.name,c.number,c.address,display(c.number)].join(" ").toLowerCase().includes(search.value.toLowerCase())||
                        (/^[+()\d .-]*\d[()\d .-]*$/.test(search.value)&&c.number.includes(search.value.replace(/\D/g,"")))));
                    if(!matches.length)continue;
                    el(results,"h4",(owner===null?(shared?"All children":"From Family list"):who+" only")+" · "+matches.length);
                    matches.forEach((c,i)=>quick(person(results,c,i),"Edit contact",()=>editor(c)));
                  }
                  if(!results.children.length)el(results,"p","No matching contacts");
                };
                search.oninput=render;render();
              }
            }
          };
          openDirectory=page=>{
            if(page==="policies"&&d.children[child.value].textZones)policies();
            else if(page==="policies"){
              start("policies","Policies");
              el(stage,"p","Texting policies are unavailable for this child. Check profile and location permissions.");
            }else show(page||(requestsFor(child.value).length?"requests":this.bookPage||"familyBook"));
          };
          child.onchange=()=>{
            if(!discardDraft()){child.value=this.directoryChild;return}
            openDirectory(this.directoryPage==="familyBook"?"book":this.directoryPage);
          };
          this.updateRequests=(items,revision)=>{
            if(revision!==d.revision){
              if(this.contactsOpen && this.directoryPage==="requests" && !editingContact){
                this.refresh();
                return;
              }
              // Never rebase an open editor onto a different household revision.
            }
            d.suggestions=items;
            pending=Object.entries(items);
            const tab=main.querySelector('.primaryNav [data-page="contacts"]');
            if(tab)tab.lastChild.textContent="Contacts"+(pending.length?" · "+pending.length+" pending":"");
            const requestTab=stage.querySelector('[data-tab="requests"]');
            if(requestTab)requestTab.textContent="Requests ("+requestsFor(child.value).length+")";
            if(this.contactsOpen && !editingContact && this.directoryPage==="requests")show("requests");
            else renderChild();
            const banner=main.querySelector(".incomingContacts");
            if(banner){
              banner.replaceChildren();
              banner.hidden=!pending.length;
              for(const k of children){
                const count=requestsFor(k).length;
                if(count)quick(banner,"Review "+k+"’s contact requests ("+count+")",()=>{
                  if(this.contactsOpen&&!discardDraft())return;
                  child.value=k;
                  this.directoryChild=k;
                  this.directoryPage="requests";
                  this.contactsOpen=true;
                  return this.refresh();
                });
              }
            }
          };
          openDirectory(this.contactsOpen?this.directoryPage:null);
        }
        const raw=el(b,"details");
        el(raw,"summary","Advanced · Approved family numbers");
        el(raw,"p","Removing a number also removes its saved contact details.");
        const n=field(raw,"International numbers separated by commas",d.family.join(", "));
        btn(raw,"Save family list",()=>save("family",{numbers:parse(n.value)}));
      }
      el(main,"h2","Children");
      const editableProfiles=Object.keys(d.profiles||{}).filter(k=>!d.profiles[k].zoneRestricted);
      const zoneNotice="Editing and pairing require Kids Phone location permission and Home Assistant access to the configured zones.";
      for(const [name,c] of Object.entries(d.children)){
        const b=block(name+" · "+c.profile);
        childPanels.set(name,b);
        if(c.zoneRestricted){
          el(b,"p",zoneNotice);
          continue;
        }
        if(can("manage")){
          const names=Object.fromEntries(editableProfiles.map(k=>[k,k]));
          const profile=select(b,"Profile",names,c.profile);
          profile.disabled=!can("profiles");
          const n=can("contacts")?field(b,"Additional approved numbers",c.numbers.join(", ")):null;
          const overrides=c.overrides||{};
          const fields={};
          let apps,limits,texting,timeOverride,scheduleOverride,contactOverride,appOverride,installOverride,breaks;
          if(can("profiles")){
            el(b,"small","Leave parent access durations blank to use the profile defaults.");
            for(const [key,label] of Object.entries({weekday:"Weekday minutes",weekend:"Weekend minutes",onlineMinutes:"Online parent minutes",offlineMinutes:"Offline parent minutes"})){
              if(deferred(key))continue;
              const x=field(b,label,overrides[key]??"","number");
              x.min=1;x.max=1440;fields[key]=x;
            }
            breaks=breakEditor(b,overrides.breaks,()=>d.profiles[profile.value].breaks||[]);
            if(screenTime)limits=limitEditor(b,overrides.appMinutes,()=>d.profiles[profile.value],overrides.individual);
            texting=textingEditor(b,overrides.texting,()=>d.profiles[profile.value]);
            if(!editTexting && overrides.texting===undefined){
              for(const option of profile.options)
                option.disabled=(d.profiles[option.value].texting??"approved")!==(d.profiles[c.profile].texting??"approved");
            }
            const updateTexting=()=>{
              const mode=texting.update();
              if(contactOverride)contactOverride.disabled=mode!=="approved";
            };
            profile.onchange=()=>{
              updateTexting();
              apps?.update();
              limits?.update();
              breaks.update();
              for(const [key,x] of Object.entries(fields))x.placeholder="Profile · "+d.profiles[profile.value][key];
            };
            profile.onchange();
            if(screenTime)timeOverride=select(b,"Extra time requests",{"":"Follow profile",yes:"Allow",no:"Disable"},
              overrides.requests?.time?.enabled===undefined?"":overrides.requests.time.enabled?"yes":"no");
            scheduleOverride=select(b,"Schedule requests",{"":"Follow profile",yes:"Allow",no:"Disable"},
              overrides.requests?.schedule?.enabled===undefined?"":overrides.requests.schedule.enabled?"yes":"no");
            el(b,"small","Lets this child ask to use optional apps during a break, before opening or after bedtime. A parent must approve each exception.");
            contactOverride=select(b,"Contact requests",{"":"Follow profile",yes:"Allow",no:"Disable"},
              overrides.requests?.contact?.enabled===undefined?"":overrides.requests.contact.enabled?"yes":"no");
            texting.choice.onchange=updateTexting;
            updateTexting();
            el(b,"small","Lets this child request a new number temporarily. The saved preference applies only with Send and receive.");
            appOverride=select(b,"App requests",{"":"Follow profile",yes:"Allow",no:"Disable"},
              overrides.requests?.app?.enabled===undefined?"":overrides.requests.app.enabled?"yes":"no");
            el(b,"small","Only apps set to Ask a parent are eligible for temporary access.");
            installOverride=select(b,"Installation requests",{"":"Follow profile",yes:"Allow",no:"Disable"},
              overrides.requests?.install?.enabled===undefined?"":overrides.requests.install.enabled?"yes":"no");
            el(b,"small","This child may request a parent installation only for eligible missing apps set to Request installation.");
            apps=appEditor(b,overrides.apps,()=>d.profiles[profile.value]);
            if(Object.keys(overrides).length && (editTexting || overrides.texting===undefined))btn(b,"Reset all overrides",async()=>{
              if(confirm("Keep the child’s contacts and restore all profile settings?"))
                await save("child",{name,profile:c.profile,overrides:{}});
            });
          }
          btn(b,"Save child",async()=>{
            const args={name,profile:profile.value};
            if(n)args.numbers=parse(n.value);
            if(apps){
              const patch=Object.fromEntries(Object.entries(overrides).filter(([k])=>!fields[k]&&k!=="apps"));
              for(const [key,x] of Object.entries(fields)){
                if(!x.checkValidity())throw Error();
                if(x.value!=="")patch[key]=Number(x.value);
              }
              if(editTexting){
                if(texting.choice.selectedIndex<0)throw Error();
                if(texting.choice.value)patch.texting=texting.choice.value;
                else delete patch.texting;
              }
              const rules=breaks.read();
              if(rules===false)return;
              if(rules===undefined)delete patch.breaks;
              else patch.breaks=rules;
              const requests={...overrides.requests};
              for(const [key,choice] of Object.entries({time:timeOverride,schedule:scheduleOverride,contact:contactOverride,app:appOverride,install:installOverride})){
                if(!choice)continue;
                const rule={...requests[key]};
                if(choice.value==="")delete rule.enabled;
                else rule.enabled=choice.value==="yes";
                if(Object.keys(rule).length)requests[key]=rule;else delete requests[key];
              }
              if(Object.keys(requests).length)patch.requests=requests;else delete patch.requests;
              const minutes=limits?.read()??overrides.appMinutes??{};
              if(minutes===false)return;
              if(Object.keys(minutes).length)patch.appMinutes=minutes;else delete patch.appMinutes;
              const map=apps.read();
              if(map===false)return;
              if(Object.keys(map).length)patch.apps=map;
              args.overrides=patch;
            }
            await save("child",args);
          });
        }
        pauseEditor(b,name,c);
        rewardEditor(b,name,c);
        switchEditor(b,name,c);
        if(c.zoneMissing)el(b,"p","A configured zone is missing. Restore it in Home Assistant or update the school zone before pairing.");
        else if(enroll){
          const form=el(b,"div");
          pairing.set(name,form);
          const origin=value=>{
            if(typeof value!=="string" || !/^https:\/\/[^/?#@\s\\]+\/?$/i.test(value))return "";
            try{
              const url=new URL(value);
              if(!url.hostname || url.port==="0" || value.replace(/\/$/,"").endsWith(":"))return "";
              return url.origin;
            }catch{return ""}
          };
          const current=origin(location.origin);
          const internal=origin(this.h.config?.internal_url);
          const remote=origin(this.h.config?.external_url);
          const local=internal || current || remote;
          const external=remote || current || internal;
          const routes=el(form,"details");
          const summary=el(routes,"summary");
          routes.open=!local && !external;
          const routeHint=el(routes,"small");
          const l=field(routes,"Local HTTPS address",local,"url");
          const e=field(routes,"External HTTPS address",external,"url");
          const notice=el(form,"p");
          notice.setAttribute("role","alert");
          const code=el(form,"div");
          let edit=0;
          const clear=()=>{edit++;code.replaceChildren();notice.textContent=""};
          clearCodes.push(clear);
          const describe=()=>{
            const addresses=[...new Set([l,e].map(input=>origin(input.value.trim())).filter(Boolean))];
            routeHint.textContent=addresses.length===1 && origin(l.value) && origin(e.value)?
              "Both fields use one shared address. The phone will try it once. Check that it works on Wi-Fi and mobile data.":
              "Use addresses for this Home Assistant that the phone can reach. The phone tries the local address first.";
            summary.textContent=addresses.length?"Connect via "+addresses.join(" or "):"Set a Home Assistant address";
          };
          describe();
          l.oninput=e.oninput=()=>{clear();describe()};
          btn(form,"Pair phone",async()=>{
            clear();
            const version=edit;
            const hosts=[];
            for(const [input,label] of [[l,"local"],[e,"external"]]){
              const value=input.value.trim();
              if(!value)continue;
              const host=origin(value);
              if(!host){
                notice.textContent="Check the "+label+" HTTPS address. Use only the server address and optional port, such as https://home.example.org:8123. Remove any dashboard path, sign-in details or query.";
                routes.open=true;
                input.focus();
                return;
              }
              if(!hosts.includes(host))hosts.push(host);
            }
            if(!hosts.length){
              notice.textContent="Enter at least one HTTPS address. Find your Home Assistant addresses in Settings → System → Network. Leave an unused field blank.";
              routes.open=true;
              l.focus();
              return;
            }
            const {qr}=await call("pair",{child:name,hosts});
            if(version!==edit)return;
            const img=el(code,"img");
            img.src=qr;
            img.alt="Single-use pairing code. Scan with Kids Phone Agent.";
            const guide=el(code,"small","Scan within three minutes. Waiting for the phone…");
            const waiting=()=>generation===this.generation && version===edit && img.isConnected;
            const checkScan=async()=>{
              if(!waiting())return;
              try{
                const latest=await call("read");
                if(!waiting())return;
                if(Object.entries(latest.devices).some(([id,v])=>!d.devices[id] && v.child===name && !v.confirmed)){
                  await this.refresh();
                  return;
                }
              }catch{
                if(!waiting())return;
                guide.textContent="Still waiting. Check your connection or choose Refresh status.";
              }
              setTimeout(checkScan,2500);
            };
            setTimeout(checkScan,2000);
            setTimeout(()=>{if(waiting()){clear();notice.textContent="QR expired. Choose Pair phone for a new code."}},180000);
          });
        }
      }
      if(can("manage")){
        if(can("unlock") && typeof d.requestEvents==="boolean"){
          const events=block("Request notifications");
          el(events,"small","Share new request types with Home Assistant automations. Other event listeners may see when a child asks for a schedule exception, temporary texting, temporary app access, installation or parent access. No name, phone number, message or device ID is included.");
          const toggle=select(events,"Send request events",{off:"Off",on:"On"},d.requestEvents?"on":"off");
          btn(events,"Save event preference",()=>save("request_events",{enabled:toggle.value==="on"}));
        }
        if(d.canExportFamily){
          const box=block("Move to hosted Kids Phone");
          el(box,"p","Download an encrypted copy of your children, approved contacts, schedules and supported settings. Your phones stay connected here. Parent accounts, phone pairings, requests and automations stay in Home Assistant.");
          el(box,"small","Parent-only texting follows the Parents contact group in the copy. Use Subscription → Restore settings in an empty hosted household, then review access before pairing.");
          if(!window.isSecureContext){
            el(box,"p","Open Home Assistant over HTTPS to download your backup.");
          }else{
            const phrase=field(box,"New backup passphrase (15 or more characters)","","password");
            const repeat=field(box,"Confirm backup passphrase","","password");
            phrase.autocomplete=repeat.autocomplete="new-password";
            phrase.dataset.transfer=repeat.dataset.transfer="true";
            const status=el(box,"p");
            status.setAttribute("role","status");
            btn(box,"Download encrypted family backup",async()=>{
              const size=Array.from(phrase.value).length;
              if(size<15 || size>256 || !phrase.value.trim()){
                status.textContent="Use 15 to 256 characters. Keep the passphrase separate from the file.";
                return;
              }
              if(phrase.value!==repeat.value){
                status.textContent="The passphrases don’t match.";
                return;
              }
              const body={phrase:phrase.value,revision:d.revision};
              phrase.value=repeat.value="";
              status.textContent="Preparing your encrypted backup…";
              try{
                const result=await this.h.callApi("POST","kids_phone/export_family",body);
                if(generation!==this.generation || document.hidden || !box.isConnected || !this.advanced)return;
                const link=document.createElement("a");
                if(result.unavailable){
                  status.textContent=result.unavailable;
                  return;
                }
                if(!result.archive)throw Error();
                link.download="family.kpf";
                link.href=URL.createObjectURL(new Blob([result.archive],{type:"application/octet-stream"}));
                try{link.click()}finally{setTimeout(()=>URL.revokeObjectURL(link.href),1000)}
                status.textContent="Check Downloads for family.kpf. Keep your passphrase safe.";
              }catch{
                status.textContent="Backup unavailable. Refresh status and check your access. Legacy texting rules, location rules and unsupported profile changes can prevent export.";
              }
            });
          }
        }
        const access=parentPanel=block("Parent permissions");
        const user=field(access,"Home Assistant user ID");
        const choices=d.rights.map(right=>{
          const box=field(access,right,"","checkbox");
          return {right,box};
        });
        const load=()=>choices.forEach(({right,box})=>box.checked=(d.permissions[user.value.trim()]||[]).includes(right));
        user.oninput=load;
        for(const uid of Object.keys(d.permissions))btn(access,uid,()=>{user.value=uid;load()});
        btn(access,"Apply permissions",async()=>{
          const rights=choices.filter(c=>c.box.checked).map(c=>c.right);
          if(confirm("Replace permissions for this user?"))await save("permissions",{user:user.value.trim(),rights});
        });
        const b=addForm=el(block("Add a child"),"div");
        const n=field(b,"Display name");
        n.maxLength=512;
        n.placeholder="First name or nickname";
        el(b,"label","Starting profile").htmlFor="start-profile";
        const p=el(b,"select");p.ariaLabel="Profile";p.id="start-profile";
        const assignable=editableProfiles.filter(x=>editTexting || (d.profiles[x].texting??"approved")==="approved");
        assignable.forEach(x=>el(p,"option",x));
        if(assignable.includes("Young Kids"))p.value="Young Kids";
        const example=el(b,"small");
        p.onchange=()=>{
          const profile=d.profiles[p.value];
          example.textContent="You can change apps and texting permissions later.";
        };
        p.onchange();
        if(assignable.length<editableProfiles.length)
          el(b,"small","Assigning a restricted texting profile requires profile and contact permissions.");
        if(!assignable.length){if(!editableProfiles.length)el(b,"small",zoneNotice);}
        else{
          el(b,"small","Children added together start with the same profile.").className="expert";
          const problem=el(b,"p");
          problem.setAttribute("role","alert");
          btn(b,"Add child",async()=>{
            const children=n.value.split(",").map(x=>x.trim());
            const chosen=p.value;
            if(children.some(x=>!x || x.startsWith("_") || x.length>64)){
              problem.textContent="Enter a name for each child. Remove any extra commas.";
              return;
            }
            const keys=children.map(x=>x.toLowerCase());
            if(new Set(keys).size!==children.length || Object.keys(d.children).some(x=>keys.includes(x.toLowerCase()))){
              problem.textContent="One of these names is already in use. Choose a different nickname.";
              return;
            }
            if(children.length===1)return save("child",{name:children[0],profile:chosen});
            if(!confirm("Add "+children.join(", ")+" with the "+chosen+" profile? Each child will have separate phone settings."))return;
            let revision=d.revision,added=0;
            try{
              for(const name of children){
                await call("child",{name,profile:chosen,expectedRevision:revision});
                added++;
                revision++;
              }
            }catch(error){
              if(generation===this.generation)problem.textContent="Confirmed "+added+" of "+children.length+". Refresh and check the family list before adding any remaining names.";
              throw error;
            }
            await this.refresh();
          });
          n.oninput=()=>{problem.textContent="";b.querySelector("button").textContent=n.value.includes(",")?"Add children":"Add child"};
        }
      }
      if(can("profiles")){
        profilesPanel=el(main,"h2","Starter profiles");
        for(const [name,p] of Object.entries(d.profiles)){
          const holder=el(main,"section");
          const b=el(holder,"details");
          el(b,"summary",name+" · Apps and settings");
          if(p.zoneRestricted||p.editRestricted){
            el(b,"p",zoneNotice);
            continue;
          }
          const f={};
          if(editTexting || (p.texting??"approved")==="approved")btn(b,"Duplicate",async()=>{
            const copy=prompt("New profile name")?.trim();
            if(copy && !Object.hasOwn(d.profiles,copy))await save("profile",{name:copy,source:name,settings:{}});
          });
          if(["Young Kids","Older Kids","Teens"].includes(name) && (editTexting || (p.texting??"approved")==="approved"))btn(b,"Restore defaults",async()=>{
            if(confirm("Restore defaults for every child using this profile?"))await save("reset",{name});
          });
          const readApps=appEditor(b,p.apps);
          el(b,"small","Parent session lengths apply on the phone. Schedules also control optional apps in the test kiosk. The launcher checks school zones at launch. A prepared Device Owner kiosk also checks while apps run. Apply DNS and VPN manually in the Device Owner agent.");
          const controls=el(b,"div");controls.className="grid";
          for(const [k,title] of Object.entries({staleMinutes:"Mark reports stale after minutes",vpn:"Installed VPN package (optional)",onlineMinutes:"Online parent minutes",weekday:"Weekday minutes",weekend:"Weekend minutes",offlineMinutes:"Offline parent minutes",weekdayStart:"Weekday start",weekendStart:"Weekend start",end:"End time",individual:"Per-app minutes (0 means shared only)",dns:"Private DNS host"}))
          {
            if(deferred(k))continue;
            const input=field(controls,title,p[k],typeof p[k]==="number"?"number":(k.endsWith("Start")||k==="end")?"time":"text");
            if(input.type==="number"){input.min=k==="individual"?0:1;input.max=1440}
            input.required=k!=="vpn";
            f[k]=input;
          }
          const dailyLimits=screenTime && limitEditor(b,p.appMinutes);
          const breaks=breakEditor(b,p.breaks);
          const zoneOptions={"":"No school restriction"};
          for(const id of d.availableZones||[])zoneOptions[id]=id;
          if(p.school.zone)zoneOptions[p.school.zone]=p.school.zone;
          const zone=select(b,"Weekday school zone",zoneOptions,p.school.zone);
          zone.disabled=!can("location");
          el(b,"small","School rules need a fresh precise location on the phone. Otherwise the regular schedule applies.");
          const families="family.cloudflare-dns.com",standard="one.one.one.one";
          const resolver=select(b,"DNS preset",{[families]:"Cloudflare Families",[standard]:"Cloudflare standard",custom:"Custom provider"},
            [families,standard].includes(p.dns)?p.dns:"custom");
          resolver.onchange=()=>{if(resolver.value!=="custom")f.dns.value=resolver.value;else f.dns.focus()};
          f.dns.oninput=()=>{resolver.value=[families,standard].includes(f.dns.value)?f.dns.value:"custom"};
          const schoolStart=field(b,"School starts",p.school.start,"time");
          const schoolEnd=field(b,"School ends",p.school.end,"time");
          schoolStart.required=schoolEnd.required=true;
          const texting=textingEditor(b,p.texting);
          const requests={};
          for(const key of ["time","schedule","contact","app","install"]){
            if(deferred(key))continue;
            const rule=p.requests?.[key];
            if(!rule)continue;
            const schedule=key==="schedule",contact=key==="contact",app=key==="app",install=key==="install";
            el(b,"h3",install?"Installation requests":app?"Temporary app access":contact?"Temporary texting":schedule?"Schedule exceptions":"Extra time");
            el(b,"small",install?
              "Set a missing app to Request installation. Approval starts a time window for parent follow-up. A parent still installs the app separately and the shortcut stays hidden.":
              app?
              "Set eligible apps to Ask a parent and prepare the Device Owner kiosk again. Each approval applies to one phone. Schedules and school restrictions still apply.":
              contact?
              "Only children using Send and receive can ask to text a new number. A parent must approve each number for one phone. Access ends by local midnight. Earlier texts stay hidden.":
              schedule?
              "Let children request a temporary exception to one weekly break, opening time or bedtime. The timer starts on approval and ends no later than the end of that interval. Other schedule rules, school restrictions and time budgets stay in effect.":
              "Approval starts the timer immediately and increases the shared daily allowance on one phone. Per-app limits and schedules still apply.");
            const enabled=select(b,install?"Allow installation requests":app?"Allow app requests":contact?"Allow contact requests":schedule?"Allow schedule requests":"Allow extra time requests",{yes:"Yes",no:"No"},rule.enabled?"yes":"no");
            const limits={};
            const labels=install?
              {minutes:"Maximum handoff minutes",expires:"Installation request expires after minutes",cooldown:"Wait after declining an installation request (minutes)"}:
              app?
              {minutes:"Maximum app minutes",expires:"App request expires after minutes",cooldown:"Wait after declining an app request (minutes)"}:
              contact?
              {minutes:"Maximum contact minutes",expires:"Contact request expires after minutes",cooldown:"Wait after declining a contact request (minutes)"}:
              schedule?
              {minutes:"Maximum exception minutes",expires:"Schedule request expires after minutes",cooldown:"Wait after declining a schedule request (minutes)"}:
              {minutes:"Maximum extra minutes",expires:"Request expires after minutes",cooldown:"Wait after a decline (minutes)"};
            for(const [name,label] of Object.entries(labels)){
              const maximum=(schedule || contact || app || install) && name==="minutes"?60:1440;
              const x=field(b,label,Math.min(rule[name],maximum),"number");
              x.min=1;x.max=maximum;x.required=true;
              limits[name]=x;
            }
            requests[key]={enabled,limits};
          }
          btn(b,"Review changes",async()=>{
            const settings={apps:readApps.read(),breaks:breaks.read()};
            if(settings.apps===false)return;
            if(editTexting){
              if(!Object.hasOwn(textingModes,texting.choice.value))throw Error();
              settings.texting=texting.choice.value;
            }
            settings.appMinutes=screenTime?dailyLimits.read():(p.appMinutes??{});
            if(settings.appMinutes===false)return;
            if(settings.breaks===false)return;
            for(const [key,{enabled,limits}] of Object.entries(requests)){
              const request={enabled:enabled.value==="yes"};
              for(const [k,x] of Object.entries(limits)){
                if(!x.reportValidity())return;
                request[k]=+x.value;
              }
              settings.requests??={};
              settings.requests[key]=request;
            }
            for(const [k,x] of Object.entries(f)){
              if(!x.reportValidity())return;
              settings[k]=x.type==="number"?+x.value:x.value;
            }
            if(!schoolStart.reportValidity()||!schoolEnd.reportValidity())return;
            settings.school={zone:zone.value,start:schoolStart.value,end:schoolEnd.value};
            settings.zones=zone.value?[zone.value]:[];
            const preview=await call("preview",{name,settings,expectedRevision:d.revision});
            const review=["Apply to "+(preview.affected.join(", ")||"this profile")+"?"];
            if(editTexting && settings.texting!==(p.texting??"approved")){
              review.push("Texting · "+textingModes[settings.texting]+". Child overrides stay in effect.");
              if(settings.texting==="off")review.push("Earlier texts stay hidden after texting resumes.");
              const kept=preview.affected.filter(child=>d.children[child]?.overrides?.texting!==undefined);
              if(kept.length)review.push("Kept texting overrides · "+kept.join(", "));
            }
            const changed=(before={},after={})=>[...new Set([...Object.keys(before),...Object.keys(after)])]
              .filter(pkg=>before[pkg]!==after[pkg]);
            const accessChanges=changed(p.apps,settings.apps);
            const limitChanges=changed(p.appMinutes,settings.appMinutes);
            if(accessChanges.length || limitChanges.length){
              review.push("Child overrides stay in effect.");
              if(can("manage")){
                const exceptions=[];
                const appName=pkg=>pkg===musicPackage?"Apple Music":pkg;
                for(const child of preview.affected){
                  const overrides=d.children[child]?.overrides;
                  if(!overrides)continue;
                  for(const pkg of accessChanges){
                    const rule=overrides.apps?.[pkg];
                    if(rule && rule!==settings.apps[pkg])
                      exceptions.push(child+" · "+appName(pkg)+" · "+appModes[rule]);
                  }
                  for(const pkg of limitChanges){
                    const minutes=overrides.appMinutes?.[pkg];
                    if(minutes!==undefined && minutes!==settings.appMinutes[pkg])
                      exceptions.push(child+" · "+appName(pkg)+" · "+(minutes===0?"shared time only":minutes+" min"));
                  }
                }
                if(exceptions.length){
                  review.push("Different child settings",...exceptions.slice(0,8));
                  if(exceptions.length>8)review.push((exceptions.length-8)+" more. Check each child before applying.");
                }
              }
            }
            if(confirm(review.join("\n")))await save("profile",{name,settings})});
        }
      }
      const studioEnabled=d.studio && d.catalog && !d.recovery && !Object.keys(d.restorePhones||{}).length;
      const renderStudio=(place,page="family",child)=>{
        const area=el(place,"div");
        area.className="studio";
        el(area,"h2","Phone policies");
        phonePolicies(area,d,el,field,validPackage,async (args,section)=>{
          this.studioResume=section;
          try{await save("studio",{...args,expectedRevision:d.revision})}
          finally{this.studioResume=null}
        },page,child,policyReports,paintReport);
      };
      if(!enroll && studioEnabled)renderStudio(el(main,"section"));
      if(!enroll || d.recovery || Object.keys(d.restorePhones||{}).length)return;
      const tools=el(main,"nav");
      tools.className="bar";
      tools.setAttribute("aria-label","Dashboard views");
      refresh.classList.add("quiet");
      tools.append(refresh);
      const guide=el(main,"div");
      guide.className="guided";
      const jump=el(main,"div");
      jump.className="jump expert";
      const destinations=el(jump,"select");
      destinations.setAttribute("aria-label","Go to settings");
      const targets=[];
      const link=(label,target)=>{
        const option=el(destinations,"option","Go to · "+label);
        option.value=String(targets.push(target)-1);
      };
      for(const node of Array.from(main.children).slice(Array.from(main.children).indexOf(firstDevice))){
        if([guide,tools,jump].includes(node))continue;
        if(!requests.includes(node))node.classList.add("expert");
        if(node.tagName==="SECTION")link(node.querySelector("strong,summary")?.textContent||"Settings",node);
      }
      main.insertBefore(tools,firstDevice);
      main.insertBefore(guide,firstDevice);
      main.insertBefore(jump,firstDevice);
      const goto=node=>{
        if(!node)return;
        node.tabIndex=-1;
        node.style.scrollMarginTop="80px";
        node.focus({preventScroll:true});
        node.scrollIntoView?.({block:"start"});
      };
      btn(jump,"Go to settings",()=>goto(targets[destinations.value]));
      const moves=[];
      const borrow=(node,place)=>{
        const marker=document.createComment("original position");
        node.before(marker);
        place.append(node);
        moves.push(()=>marker.replaceWith(node));
      };
      const reset=()=>{
        for(const clear of clearCodes)clear();
        for(const restore of moves.splice(0))restore();
        guide.replaceChildren();
      };
      const primary=el(tools,"div");primary.className="primaryNav";
      tools.prepend(primary);
      const mode=el(tools,"button");
      mode.className="quiet";
      const view=advanced=>{
        if(!advanced)for(const input of main.querySelectorAll("input[data-transfer]"))input.value="";
        this.advanced=advanced;this.contactsOpen=false;
        for(const tab of primary.children)tab.setAttribute("aria-pressed",String(!advanced&&tab.dataset.page==="family"));
        main.classList.toggle("simple",!advanced);
        mode.textContent=advanced?"Family overview":"Advanced settings";
        reset();
        if(!advanced)overview();
      };
      const openContacts=(page=null)=>{
        if(this.contactsOpen&&!discardDraft())return;
        if(this.advanced)view(false);
        reset();
        this.contactsOpen=true;
        borrow(familyPanel,guide);
        openDirectory(page);
        secondary(guide,"← Family overview",()=>{if(discardDraft())view(false)});
        goto(tools);
      };
      if(openDirectory){
        const tab=(page,label,icon,fn)=>{
          btn(primary,label,fn);
          const item=primary.lastElementChild;item.dataset.page=page;
          const glyph=document.createElementNS("http://www.w3.org/2000/svg","svg");
          glyph.setAttribute("viewBox","0 0 24 24");glyph.setAttribute("aria-hidden","true");
          const path=document.createElementNS(glyph.namespaceURI,"path");
          path.setAttribute("d",icon);glyph.append(path);item.prepend(glyph);
        };
        tab("family","Family","M3 10 12 3l9 7v11h-6v-7H9v7H3Z",()=>{if(!this.contactsOpen||discardDraft())view(false)});
        const incoming=el(tools,"div");incoming.className="incomingContacts";
        incoming.setAttribute("aria-live","polite");
        incoming.hidden=true;
        const count=Object.keys(d.suggestions||{}).length;
        tab("contacts","Contacts"+(count?" · "+count+" pending":""),"M5 3h15v18H5zM3 7h4M3 12h4M3 17h4M11 9a2 2 0 1 0 4 0 2 2 0 1 0-4 0M9 17q4-7 8 0",()=>openContacts());
        if(Object.values(d.children).some(c=>c.textZones))
          tab("policies","Policies","M3 6h6m4 0h8M3 12h12m4 0h2M3 18h3m4 0h11M9 4v4h4V4zM15 10v4h4v-4zM6 16v4h4v-4z",()=>openContacts("policies"));
      }
      const openStudio=(page="family",child)=>{
        if(this.contactsOpen&&!discardDraft())return;
        if(this.advanced)view(false);
        reset();this.contactsOpen=false;
        for(const tab of primary.children)tab.setAttribute("aria-pressed",String(tab.dataset.page==="studio"));
        goto(tools);
        renderStudio(guide,page,child);
      };
      if(studioEnabled){
        btn(primary,"Phone policies",()=>openStudio());
        primary.lastElementChild.dataset.page="studio";
        if(!openDirectory)btn(primary,"Family",()=>view(false));
      }
      const openSettings=node=>{
        view(true);
        goto(node);
      };
      const secondary=(parent,label,fn)=>{
        btn(parent,label,fn);
        parent.lastElementChild.classList.add("quiet");
      };
      const screen=(step,title,copy)=>{
        reset();
        intro(guide,step,title,copy);
        const task=el(guide,"div");
        task.className="task";
        return task;
      };
      const back=place=>secondary(place,"Back to family",()=>{overview();goto(guide)});
      const names=Object.keys(d.children);
      const devices=Object.entries(d.devices);
      const pending=devices.filter(([id,v])=>!v.confirmed && confirmations.has(id));
      const connect=(name,automatic=false)=>{
        const task=screen(3,"Connect "+name+"’s phone","Keep the phone nearby. You’ll need Kids Phone Agent and Kids Phone installed on it.");
        const steps=el(task,"ol");
        el(steps,"li","Open Kids Phone Agent. Set a private parent PIN or password and check that you can unlock offline.");
        el(steps,"li","Choose Pair phone below. In the agent, tap Scan Home Assistant QR.");
        el(steps,"li","This page will ask for the 8 digits shown on the phone.");
        borrow(pairing.get(name),task);
        secondary(task,"Check for phone",()=>this.refresh());
        if(!automatic){back(task);goto(guide)}
      };
      const newChild=()=>{
        const task=screen(2,"Who’s getting a phone?","Enter a name or a list of siblings separated by commas. You can change each child’s settings later.");
        borrow(addForm,task);
        if(d.canImportFamily){
          const box=el(task,"details");
          el(box,"summary","Import a hosted family backup");
          if(!window.isSecureContext){
            el(box,"p","Open Home Assistant over HTTPS to import a backup.");
            return;
          }
          el(box,"p","Use the encrypted file from Subscription before adding children or parents. Home Assistant opens it locally. You’ll pair phones separately.");
          const file=field(box,"Family backup","","file");
          file.style.maxWidth="100%";
          const phrase=field(box,"Backup passphrase","","password");
          phrase.autocomplete="off";
          const status=el(box,"p");
          status.setAttribute("role","status");
          const preview=el(box,"div");
          const active=()=>generation===this.generation && box.isConnected && !document.hidden;
          const reset=()=>{preview.replaceChildren();status.textContent=""};
          file.onchange=phrase.oninput=reset;
          const submit=async confirm=>{
            if(file.disabled || !active())return;
            const selected=file.files[0];
            if(!selected || selected.size>1400000 || !phrase.value){
              status.textContent="Choose a backup file and enter its passphrase.";
              return;
            }
            file.disabled=phrase.disabled=true;
            status.textContent=confirm?"Importing settings…":"Checking backup…";
            try{
              const archive=await selected.text();
              if(!active())return;
              const summary=await this.h.callApi("POST","kids_phone/import_family",{archive,phrase:phrase.value,confirm});
              if(!active())return;
              reset();
              if(confirm){
                file.value=phrase.value="";
                await this.refresh();
                return;
              }
              el(preview,"strong",summary.children.join(", ") || "No children");
              el(preview,"p",summary.contacts+" contacts · "+summary.periods+" schedules · "+summary.skipped+" cards without numbers skipped");
              el(preview,"p","Numbered family cards become contacts. Email, parent logins and pairings stay out of the import. Review the Parents group before pairing. Add trusted parent numbers to it for parent-only texting.");
              if(summary.weeklyBreaks)el(preview,"p","Weekly app breaks across children · "+summary.weeklyBreaks);
              if(summary.renamed)el(preview,"p","Your hosted Parents group will be called “"+summary.renamed+"” to keep its members separate from trusted parents.");
              btn(preview,"Import family settings",()=>submit(true));
            }catch{
              if(!active())return;
              reset();
              phrase.value="";
              status.textContent=confirm?"Import could not be confirmed. Refresh status before retrying.":"Check the backup file and passphrase. Only the owner of a new, empty household can import.";
            }finally{
              file.disabled=phrase.disabled=false;
            }
          };
          btn(box,"Review backup",()=>submit(false));
          box.append(preview);
        }
        if(names.length)back(task);
      };
      const full=["manage","profiles","unlock","location","updates","devices","contacts"];
      const parents=async()=>{
        const task=screen(0,"Parents","Use existing Home Assistant accounts. A full parent can manage all children, approve requests and grant access to other people.");
        const list=el(task,"div");
        list.textContent="Loading accounts…";
        back(task);
        let users=[];
        try{
          const result=await this.h.callWS({type:"config/auth/list"});
          if(generation!==this.generation || !task.isConnected)return;
          users=result.filter(u=>u.is_active && !u.system_generated && u.name && u.id);
        }catch{
          list.textContent="Only a Home Assistant administrator can list accounts. You can still review individual permissions in advanced settings.";
          secondary(task,"Review permissions",()=>openSettings(parentPanel));
          return;
        }
        list.replaceChildren();
        const names=new Set();
        const duplicate=new Set();
        for(const u of users){
          if(names.has(u.name))duplicate.add(u.name);
          names.add(u.name);
        }
        for(const u of users){
          const current=d.permissions[u.id]||[];
          const mine=u.id===this.h.user?.id;
          const row=el(list,"p");
          el(row,"strong",u.name+(mine?" (you)":""));
          const complete=full.every(r=>current.includes(r));
          el(row,"small",complete?"Full parent":current.length?"Custom permissions":"No Kids Phone access");
          if(duplicate.has(u.name))el(row,"small","Duplicate display name. Check the account ID in advanced settings.");
          else if(!mine && !complete){
            btn(row,"Make "+u.name+" a full parent",async()=>{
              if(!confirm("Give "+u.name+" full control of Kids Phone for every child? This includes managing other parents."))return;
              const fresh=await this.h.callWS({type:"config/auth/list"});
              if(generation!==this.generation || !task.isConnected)return;
              const matches=fresh.filter(account=>account.is_active && !account.system_generated && account.name===u.name);
              if(matches.length!==1 || matches[0].id!==u.id)throw Error();
              await save("permissions",{user:u.id,rights:full});
            });
          }
        }
        secondary(task,"Individual permissions",()=>openSettings(parentPanel));
      };
      const overview=()=>{
        familyReports.clear();
        reset();
        if(!names.length && addForm){newChild();return}
        if(pending.length){
          intro(guide,4,"Confirm the phone","Check the child’s name, then enter the pairing code and choose Confirm phone.");
          for(const [id,v] of pending){
            const task=el(guide,"div");
            task.className="task";
            el(task,"h3",v.child);
            if(pending.filter(([,other])=>other.child===v.child).length>1)el(task,"small","Phone ID ending in "+id.slice(-8));
            borrow(confirmations.get(id),task);
            secondary(task,"Trouble pairing?",()=>openSettings(devicePanels.get(id)));
          }
        }else if(!devices.length && names.length===1 && pairing.has(names[0])){
          connect(names[0],true);
          secondary(guide,"Add another child",newChild);
          return;
        }else{
          intro(guide,devices.length?0:3,devices.length?"Your family":"Choose a child to connect",
            devices.length?"Check the last phone report or change a child’s settings.":"Choose Connect phone on the card for the child using your test phone.");
        }
        if(parentArea)borrow(parentArea,guide);
        if(requests.length){
          el(guide,"h2","Requests");
          for(const item of requests)borrow(item,guide);
        }
        const grid=el(guide,"div");
        grid.className="family";
        for(const name of names){
          const child=d.children[name];
          const card=el(grid,"article");
          card.className="member";
          el(card,"h3",name);
          el(card,"small",child.profile);
          const phones=devices.filter(([,v])=>v.child===name);
          if(!phones.length)el(card,"p","No phone connected");
          for(const [id,v] of phones){
            const reportArea=el(card,"div");
            const drawSummary=(card,v)=>{
              const report=v.status;
              const waiting=v.rollbackDetected?"Sync blocked":!v.confirmed?"Waiting for confirmation":
                !report?"Waiting for first report":v.freshness!=="recent"?"Report out of date":
                report.revision!==d.revision?"Waiting for updated settings":null;
              const state=waiting || (report.parent===true?"Parent mode":
                report.owner===false?"Ordinary install · kids can leave the launcher":
                report.lockInterrupted===true?"Kiosk lock interrupted":
                report.owner===true && report.managed===true && report.home===true &&
                report.kiosk===true && report.parent===false && report.lockInterrupted===false &&
                report.activityGuard===true && report.systemGuard===true?
                  "Phone reported a locked kiosk":"Kiosk safeguards unconfirmed");
              el(card,"p",state);
              if(!waiting && can("contacts") && Object.hasOwn(textingModes,v.textingMode)){
                const mode=Object.hasOwn(textingModes,report.agentTexting)?report.agentTexting:null;
                if(mode)el(card,"small","Agent reported · "+textingModes[mode]);
                const ready=report.sms===true && report.textingModes===true && report.smsRead===true &&
                  report.smsReceive===true && ((mode??v.textingMode)!=="approved" ||
                    (report.smsSend===true && report.smsLine===true));
                el(card,"small",ready?"SMS role and permissions reported":"Check SMS setup in Phone details");
              }
              if(v.last)el(card,"small","Last report "+new Date(v.last*1000).toLocaleString());
            };
            if(v.confirmed){
              familyReports.set(id,()=>paintReport(id,reportArea,drawSummary));
              familyReports.get(id)();
            }else drawSummary(reportArea,v);
            if(v.confirmed){
              const checks=el(card,"details");
              el(checks,"summary","Check before handoff");
              el(checks,"p","Keep the phone with a parent until you test the locked kiosk. Pairing alone leaves ordinary phones unrestricted.");
              const steps=el(checks,"ol");
              for(const step of [
                "Try Home, Back, Recents and links inside allowed apps. Check that Settings stays blocked.",
                "Open the dialer. Test approved texts and check that other texts stay hidden, including notifications.",
                "Go offline. Check allowed apps, unlock with your parent code and wait for the kiosk to lock again."
              ])el(steps,"li",step);
            }
            if(accounts.has(id))secondary(card,phones.length>1?"Accounts · "+id.slice(-8):"Accounts",()=>{
              const section=accounts.get(id);
              section.open=true;openSettings(section);
            });
            secondary(card,phones.length>1?"Phone details · "+id.slice(-8):"Phone details",()=>openSettings(devicePanels.get(id)));
          }
          if(child.zoneRestricted || child.zoneMissing)el(card,"small","Check zone access before pairing.");
          else if(pairing.has(name)){
            const pair=()=>connect(name);
            if(!phones.length)btn(card,"Connect phone",pair);
            else if(phones.every(([,v])=>v.confirmed))secondary(card,"Pair another phone",pair);
          }
          if(studioEnabled)secondary(card,"Assign policies",()=>openStudio("family",name));
          if(!child.zoneRestricted)secondary(card,"Child settings",()=>openSettings(childPanels.get(name)));
        }
        const shortcuts=el(guide,"div");
        shortcuts.className="tools";
        if(addForm)secondary(shortcuts,"Add another child",()=>{newChild();goto(guide)});
        if(familyPanel&&!openDirectory)secondary(shortcuts,"Approved numbers",()=>openSettings(familyPanel));

        if(profilesPanel)secondary(shortcuts,"Apps and profiles",()=>openSettings(profilesPanel));
      };
      if(parentPanel && full.every(can) && this.h.user?.is_admin){
        secondary(tools,"Parents",async()=>{if(this.contactsOpen&&!discardDraft())return;this.contactsOpen=false;if(this.advanced)view(false);await parents();goto(guide)});
        tools.append(mode);
      }
      mode.onclick=()=>{if(this.contactsOpen&&!discardDraft())return;view(!this.advanced);goto(tools)};
      const resumeContacts=this.contactsOpen;
      view(Boolean(this.advanced));
      if(studioEnabled && this.studioResume && !this.advanced)openStudio(this.studioResume);
      else if(resumeContacts && openDirectory && !this.advanced)openContacts(this.directoryPage);
      if(this.updateRequests && Object.keys(d.suggestions||{}).length)this.updateRequests(d.suggestions,d.revision);
    }catch{err()}
  }
}
// Local-only policy editor. Never publish app links or contact data to an external catalog.
function phonePolicies(root,s,el,field,validPackage,send,initial,child,policyReports,paintReport){
  const labels={contacts:"Contacts",messages:"Messages",required:"Required",background:"Required Background",optional:"Optional",calendars:"Calendars",settings:"Settings"};
  const controls={brightness:"Brightness",volume:"Media volume",theme:"Light or dark mode",timeout:"Screen timeout",wallpaper:"Wallpaper",bluetooth:"Bluetooth headphones",wifi:"Connect to Wi-Fi",ringtone:"Ringtone",alarm:"Alarm clock",flashlight:"Flashlight"};
  const apps=["background","required","optional"],days=["Mon","Tue","Wed","Thu","Fri","Sat","Sun"];
  const {assignments,periods,policies}=s.studio;
  const schedule=Object.entries(periods).sort((a,b)=>b[1].priority-a[1].priority);
  const people=Object.keys(s.children);
  const impacted=(id,kind)=>people.filter(name=>kind?
    Object.values(assignments[name]||{}).some(row=>row[kind]===id):assignments[name]?.[id]);
  const button=(area,title,click,primary=false)=>{
    const b=el(area,"button",title);b.type="button";b.onclick=click;
    if(!primary)b.className="quiet";
    return b;
  };
  const check=(area,title,checked)=>{
    const box=field(area,title,"","checkbox");
    box.checked=!!checked;box.parentElement.className="toggle";
    return box;
  };
  const select=(area,label,items,value)=>{
    const node=el(el(area,"label",label),"select");
    node.setAttribute("aria-label",label);
    for(const [id,title] of items)el(node,"option",title).value=id;
    node.value=value;return node;
  };
  const tabs=el(root,"div");tabs.className="tools";
  const body=el(root,"div");
  const dialog=el(root,"dialog");dialog.setAttribute("aria-labelledby","studioTitle");
  let page=initial;
  function editor(title,submit,read){
    dialog.replaceChildren();
    const form=el(dialog,"form");
    el(form,"h2",title).id="studioTitle";
    const area=el(form,"div");
    const error=el(form,"p");error.setAttribute("role","alert");
    const save=el(form,"button",submit);save.type="submit";
    const cancel=button(form,"Cancel",()=>dialog.close());
    form.onsubmit=async event=>{
      event.preventDefault();
      if(save.disabled)return;
      error.textContent="";
      save.disabled=cancel.disabled=true;
      try{
        const args=read();
        try{await send(args,page)}
        catch{error.textContent="Could not confirm the change. Check names and priorities, then refresh to check for another parent’s changes."}
      }catch(e){error.textContent=e.message}
      finally{save.disabled=cancel.disabled=false}
    };
    dialog.oncancel=e=>{if(save.disabled)e.preventDefault()};
    dialog.showModal();
    return area;
  }
  const fallback={contacts:"Approved contacts",messages:"Profile texting",calendars:"Hidden",settings:"Locked"};
  function assign(name){
    const rows=JSON.parse(JSON.stringify(assignments[name]||{}));rows.everyday??={};
    const area=editor(name+" · Assign policies","Save assignments",()=>({op:"assign",child:name,rows}));
    el(area,"p","Everyday applies 24/7. A single period can replace selected policies. Higher priority wins.");
    const tabs=el(area,"div");tabs.className="tools";
    const panel=el(area,"div");

    function edit(id){
      tabs.replaceChildren();panel.replaceChildren();
      for(const [key,p] of [["everyday",{name:"Everyday"}],...schedule])
        button(tabs,p.name,()=>edit(key),id===key).setAttribute("aria-pressed",String(id===key));
      if(id!=="everyday"){
        const p=periods[id],use=check(panel,"Use "+p.name+" · "+p.start+" – "+p.end,!!rows[id]);
        use.onchange=()=>{if(use.checked)rows[id]={};else delete rows[id];edit(id)};
        if(!use.checked)return;
      }
      const grid=el(panel,"div");grid.className="grid";
      const preview=el(panel,"aside");preview.setAttribute("role","status");
      function update(){
        preview.replaceChildren();
        const current={...rows.everyday,...rows[id]},first=new Map();
        el(preview,"b","Assignment preview · "+(periods[id]?.name||"Everyday"));
        for(const kind of apps){
          const list=[];
          for(const pkg of policies[kind][current[kind]]?.value||[]){
            const title=s.catalog[pkg]||pkg;
            if(first.has(pkg))el(preview,"p",title+" · "+labels[first.get(pkg)]+" wins over "+labels[kind]).className="warning";
            else {first.set(pkg,kind);list.push(title)}
          }
          if(list.length)el(preview,"div",labels[kind]+" · "+list.join(", "));
        }
        for(const kind of ["contacts","messages","calendars","settings"])
          el(preview,"div",labels[kind]+" · "+(policies[kind][current[kind]]?.name||fallback[kind]));
      }
      for(const [kind,label] of Object.entries(labels)){
        const base=fallback[kind]||"Profile app rules";
        const inherit=id==="everyday"?base:"Everyday · "+(policies[kind][rows.everyday[kind]]?.name||base);
        const options=Object.entries(policies[kind]).map(([key,p])=>[key,p.name]);
        const pick=select(grid,label,[["",inherit],...options],rows[id][kind]||"");
        pick.onchange=()=>{if(pick.value)rows[id][kind]=pick.value;else delete rows[id][kind];update()};
      }
      update();
      if(!schedule.length)el(panel,"small","Create a period in Schedules for time-based changes.");
      el(panel,"small","Saving activates these policies. Unassigned calendars are hidden. Existing texting and contact restrictions may limit access further. Verify changes on the phone.");
    }
    edit("everyday");
  }
  function period(id,p={name:"",days:[1,2,3,4,5],start:"08:00",end:"15:00",priority:Math.min(999,(schedule[0]?.[1].priority||0)+1)}){
    const area=editor("Time period","Save period",()=>{
      const item={name:name.value.trim(),days:boxes.flatMap((box,i)=>box.checked?[i+1]:[]),start:start.value,end:end.value,priority:Number(priority.value)};
      if(!item.days.length||item.start===item.end)throw Error("Select days and two different times.");
      if(schedule.some(([key,v])=>id!==key&&v.priority===item.priority))throw Error("Choose a unique priority.");
      return {op:"period",id,item};
    });
    const name=field(area,"Period name",p.name);name.required=true;name.maxLength=64;
    const row=el(area,"div");row.className="days";
    const boxes=days.map((day,i)=>check(row,day,p.days.includes(i+1)));
    const start=field(area,"Starts",p.start,"time"),end=field(area,"Ends",p.end,"time"),priority=field(area,"Priority",p.priority,"number");
    priority.min=1;priority.max=999;priority.required=start.required=end.required=true;
    el(area,"small","Uses the phone’s local time. Overnight periods begin on the selected days. Higher priorities win.");
    if(id)el(area,"p","Used by "+(impacted(id).join(", ")||"no children"));
  }
  function appPicker(root,s,value){
    const set=new Set(value),search=field(root,"Search apps or paste a Play link","","search");
    const chosen=el(root,"div",""),list=el(root,"div","");
    const catalog=Object.assign(Object.create(null),s.catalog);
    for(const kind of apps)for(const policy of Object.values(s.studio.policies[kind]))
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
      if(validPackage(id))catalog[id]??=id;
      for(const pkg of new Set([...set,...Object.keys(catalog)])){
        const label=catalog[pkg]||pkg;
        if(!set.has(pkg)&&q&&(!id||!(label+" "+pkg).toLowerCase().includes(id.toLowerCase())))continue;
        const row=el(set.has(pkg)?chosen:list,"div","");row.className="listing";
        const info=el(row,"div","");
        el(info,"b",label);el(info,"div",s.catalog[pkg]?pkg:"Private package · Verify before installing");
        button(row,set.has(pkg)?"Remove":"Add",()=>{if(set.has(pkg))set.delete(pkg);else set.add(pkg);draw();});
      }
      if(!list.childElementCount&&q)el(list,"p","No other matches. Paste the full Google Play listing link.");
    }
    search.oninput=draw;draw();
    el(root,"p","Play links stay local. Check the package and publisher before installing.");
    return ()=>[...set];
  }
  function policyEditor(kind,id,policy){
    const root=editor(labels[kind]+" policy","Save policy",()=>({op:"policy",kind,id,item:{name:name.value.trim(),value:read()}}));
    const name=field(root,"Policy name",policy?.name||"");name.required=true;name.maxLength=64;
    const value=policy?.value;let read;
    if(id)el(root,"p","Used by "+(impacted(id,kind).join(", ")||"no children"));
    if(apps.includes(kind))read=appPicker(root,s,value||[]);
    else if(kind==="messages"){
      const mode=select(root,"Texting",Object.entries({approved:"Send and receive",receive:"Receive only",off:"Off"}),value||"approved");
      el(root,"p","Contacts determines who can exchange messages.");read=()=>mode.value;
    }else if(kind==="calendars"){
      const entries=[];
      function add(key="",[mode,notify]=["read",false]){
        const row=el(root,"article","");
        const title=field(row,"Synced calendar name",key);
        const pick=select(row,"Access",[["read","Read only"],["write","Read/write"],["hidden","Hidden"]],mode);
        const reminders=check(row,"Show a reminder on the launcher 15 minutes before timed events",notify);
        pick.onchange=()=>{reminders.disabled=pick.value==="hidden";};
        entries.push({title,pick,reminders});
      }
      el(root,"p","Use distinct synced calendar names. Read/write allows adding events and editing single timed events without guests in the next 30 days after parent setup. Reminders show the time on the Kids Phone home screen. They do not trigger system notifications.");
      for(const [k,v] of Object.entries(value||{}))add(k,v);
      button(root,"Add calendar",()=>add());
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
      if(kind==="settings")el(root,"p","The preview supports launcher brightness, media volume, theme, wallpaper and flashlight. Screen timeout requires a managed phone. One-time alarms and built-in ringtones require parent setup. Managed phones can select saved personal Wi-Fi networks. Enabling Bluetooth turns on the radio for all paired devices, including headphones. Parents pair new devices.");
      const items=kind==="settings"?controls:{all:"All approved",family:"Family contacts",parents:"Parents group",...Object.fromEntries(s.groups.filter(g=>!["all","family","parents","Parents"].includes(g)).map(g=>[g,"Group · "+g]))};
      const boxes=Object.entries(items).map(([key,label])=>[key,check(root,label,value?.includes(key)||(key==="parents"&&value?.includes("Parents")))]);
      if(kind==="contacts")el(root,"p","Any selected group grants access. No selections means nobody.");
      read=()=>boxes.filter(([,input])=>input.checked).map(([k])=>k);
    }
  }
  function show(key){
    page=key;
    policyReports.clear();
    body.replaceChildren();
    for(const tab of tabs.children){
      const selected=tab.dataset.section===key;
      tab.setAttribute("aria-pressed",String(selected));tab.className=selected?"":"quiet";
    }
    if(key==="family"){
      el(body,"p","Start with Everyday. Add a shared schedule only if a child needs different rules at certain times.");
      if(!people.length)el(body,"p","Add a child in Family to assign policies.");
      for(const name of people){
        const card=el(body,"section"),rows=assignments[name];
        el(card,"h3",name);
        if(!rows)el(card,"p","Using the original profile and child settings.");
        else {
          el(card,"p","Everyday");
          const list=el(card,"div");list.className="grid";
          for(const [kind,label] of Object.entries(labels)){
            const row=el(list,"div");
            el(row,"small",label);
            el(row,"b",policies[kind][rows.everyday?.[kind]]?.name||fallback[kind]||"Profile app rules");
          }
          const periods=schedule.filter(([id])=>rows[id]).map(([,p])=>p.name);
          el(card,"p",periods.length?"Overrides · "+periods.join(", "):"Everyday only");
          for(const [id,v] of Object.entries(s.devices)){
            if(v.child!==name||!v.confirmed)continue;
            const area=el(card,"div");
            const drawPolicy=(card,v,report)=>{
              const recent=report && !v.rollbackDetected && v.freshness==="recent" && report.revision===s.revision;
              el(card,"small","Phone "+id.slice(-6)+" · "+(recent?"Reported period · "+report.period:"Waiting for a current policy report"));
              if(recent && Object.keys(report.apps||{}).length){
                const details=el(card,"details");el(details,"summary","App status");
                const status={installed:"Installed",missing:"Needs installation",requested:"Install requested",available:"Available",paused:"Outside current list",locationGranted:"Location granted",locationLimited:"Foreground location only",locationDenied:"Location off"};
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
                for(const [pkg,value] of Object.entries(report.apps)){
                  const code=report.checks?.[pkg];
                  el(details,"p",[(s.catalog[pkg]||pkg),status[value]||"Unknown",checks[code]].filter(Boolean).join(" · "));
                  if(["controlOnly","controlMissing","removalOpen","notSuspended","unknown"].includes(code))details.open=true;
                }
              }
            };
            policyReports.set(id,()=>paintReport(id,area,drawPolicy));
            policyReports.get(id)();
          }
        }
        button(card,"Assign policies",()=>assign(name),true);
        if(rows)button(card,"Use original settings",()=>editor("Remove assignments for "+name+"?","Use original settings",()=>({op:"assign",child:name,rows:{}})).append("All overrides will be removed. Original profile rules may allow more access, including synced calendars."));
      }
      return;
    }
    if(key==="schedules"){
      el(body,"p","Create once and enable for each child in Everyday & overrides. The highest matching priority wins.");
      button(body,"New period",()=>period(),true);
      for(const [name,start,end,priority,days] of [["School","08:00","15:00",10,[1,2,3,4,5]],["Sleep","20:00","07:00",20,[1,2,3,4,5,6,7]]])
        if(!schedule.some(([,p])=>p.name===name))button(body,"Use "+name,()=>period(undefined,{name,start,end,priority,days}));
      for(const [id,p] of schedule){
        const card=el(body,"section");
        el(card,"h3",p.name+" · Priority "+p.priority);
        el(card,"p",p.days.map(i=>days[i-1]).join(" ")+" · "+p.start+" – "+p.end);
        el(card,"small","Used by "+(impacted(id).join(", ")||"no children"));
        button(card,"Edit period",()=>period(id,p));
        button(card,"Remove period",()=>editor("Remove "+p.name+"?","Remove",()=>({op:"period",id,remove:true})).append("This removes its overrides for every child."));
      }
      return;
    }
    if(key==="apps")el(body,"p","Choose one list of each type. Background takes priority over Required, then Optional. Background apps stay hidden. Installation, permissions and background operation require verification on the phone.");
    if(key==="contacts")el(body,"p","Use Contacts to manage group membership for each child. A match in any allowed group grants access.");
    for(const kind of key==="apps"?["required","background","optional"]:[key]){
      const area=el(body,"section");el(area,"h3",labels[kind]);
      button(area,"New "+labels[kind]+" policy",()=>policyEditor(kind),true);
      const items=Object.entries(policies[kind]);
      for(const [id,p] of items){
        const row=el(area,"div");row.className="listing";
        const info=el(row,"div");el(info,"b",p.name);
        const users=impacted(id,kind);
        if(apps.includes(kind))el(info,"div",p.value.map(pkg=>s.catalog[pkg]||pkg).join(", ")||"Empty list");
        el(info,"small",users.length?"Used by "+users.join(", "):"Unassigned");
        button(row,"Edit",()=>policyEditor(kind,id,p));
        if(!users.length && items.length>1)button(row,"Delete",()=>editor("Delete "+p.name+"?","Delete",()=>({op:"policy",kind,id,remove:true})).append("This policy is not assigned to any child."));
      }
    }
  }
  for(const [key,title] of Object.entries({family:"Everyday & overrides",schedules:"Schedules",contacts:"Contacts",apps:"Apps",messages:"Messages",calendars:"Calendars",settings:"Settings"}))
    button(tabs,title,()=>show(key)).dataset.section=key;
  show(initial);
  if(child)assign(child);
}
customElements.define("kids-phone-panel",KidsPanel);

/* libphonenumber-js 1.13.19, bundle/libphonenumber-min.js (offline)
(The MIT License)

Copyright (c) 2016 @catamphetamine <purecatamphetamine [at] gmail.com>

Permission is hereby granted, free of charge, to any person obtaining
a copy of this software and associated documentation files (the
'Software'), to deal in the Software without restriction, including
without limitation the rights to use, copy, modify, merge, publish,
distribute, sublicense, and/or sell copies of the Software, and to
permit persons to whom the Software is furnished to do so, subject to
the following conditions:

The above copyright notice and this permission notice shall be
included in all copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED 'AS IS', WITHOUT WARRANTY OF ANY KIND,
EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF
MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT.
IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY
CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT,
TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE
SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
*/
function phoneTools(){
  const exports={},module={exports};
  !function(t,e){"object"==typeof exports&&"undefined"!=typeof module?e(exports):"function"==typeof define&&define.amd?define(["exports"],e):e((t="undefined"!=typeof globalThis?globalThis:t||self).libphonenumber={})}(this,function(t){"use strict";var e={version:4,country_calling_codes:{1:["US","AG","AI","AS","BB","BM","BS","CA","DM","DO","GD","GU","JM","KN","KY","LC","MP","MS","PR","SX","TC","TT","VC","VG","VI"],7:["RU","KZ"],20:["EG"],27:["ZA"],30:["GR"],31:["NL"],32:["BE"],33:["FR"],34:["ES"],36:["HU"],39:["IT","VA"],40:["RO"],41:["CH"],43:["AT"],44:["GB","GG","IM","JE"],45:["DK"],46:["SE"],47:["NO","SJ"],48:["PL"],49:["DE"],51:["PE"],52:["MX"],53:["CU"],54:["AR"],55:["BR"],56:["CL"],57:["CO"],58:["VE"],60:["MY"],61:["AU","CC","CX"],62:["ID"],63:["PH"],64:["NZ"],65:["SG"],66:["TH"],81:["JP"],82:["KR"],84:["VN"],86:["CN"],90:["TR"],91:["IN"],92:["PK"],93:["AF"],94:["LK"],95:["MM"],98:["IR"],211:["SS"],212:["MA","EH"],213:["DZ"],216:["TN"],218:["LY"],220:["GM"],221:["SN"],222:["MR"],223:["ML"],224:["GN"],225:["CI"],226:["BF"],227:["NE"],228:["TG"],229:["BJ"],230:["MU"],231:["LR"],232:["SL"],233:["GH"],234:["NG"],235:["TD"],236:["CF"],237:["CM"],238:["CV"],239:["ST"],240:["GQ"],241:["GA"],242:["CG"],243:["CD"],244:["AO"],245:["GW"],246:["IO"],247:["AC"],248:["SC"],249:["SD"],250:["RW"],251:["ET"],252:["SO"],253:["DJ"],254:["KE"],255:["TZ"],256:["UG"],257:["BI"],258:["MZ"],260:["ZM"],261:["MG"],262:["RE","YT"],263:["ZW"],264:["NA"],265:["MW"],266:["LS"],267:["BW"],268:["SZ"],269:["KM"],290:["SH","TA"],291:["ER"],297:["AW"],298:["FO"],299:["GL"],350:["GI"],351:["PT"],352:["LU"],353:["IE"],354:["IS"],355:["AL"],356:["MT"],357:["CY"],358:["FI","AX"],359:["BG"],370:["LT"],371:["LV"],372:["EE"],373:["MD"],374:["AM"],375:["BY"],376:["AD"],377:["MC"],378:["SM"],380:["UA"],381:["RS"],382:["ME"],383:["XK"],385:["HR"],386:["SI"],387:["BA"],389:["MK"],420:["CZ"],421:["SK"],423:["LI"],500:["FK"],501:["BZ"],502:["GT"],503:["SV"],504:["HN"],505:["NI"],506:["CR"],507:["PA"],508:["PM"],509:["HT"],590:["GP","BL","MF"],591:["BO"],592:["GY"],593:["EC"],594:["GF"],595:["PY"],596:["MQ"],597:["SR"],598:["UY"],599:["CW","BQ"],670:["TL"],672:["NF"],673:["BN"],674:["NR"],675:["PG"],676:["TO"],677:["SB"],678:["VU"],679:["FJ"],680:["PW"],681:["WF"],682:["CK"],683:["NU"],685:["WS"],686:["KI"],687:["NC"],688:["TV"],689:["PF"],690:["TK"],691:["FM"],692:["MH"],850:["KP"],852:["HK"],853:["MO"],855:["KH"],856:["LA"],880:["BD"],886:["TW"],960:["MV"],961:["LB"],962:["JO"],963:["SY"],964:["IQ"],965:["KW"],966:["SA"],967:["YE"],968:["OM"],970:["PS"],971:["AE"],972:["IL"],973:["BH"],974:["QA"],975:["BT"],976:["MN"],977:["NP"],992:["TJ"],993:["TM"],994:["AZ"],995:["GE"],996:["KG"],998:["UZ"]},countries:{AC:["247","00","(?:[01589]\\d|[2-467])\\d{4}",[5,6]],AD:["376","00","(?:1|6\\d)\\d{7}|[135-9]\\d{5}",[6,8,9],[["(\\d{3})(\\d{3})","$1 $2",["[135-9]"]],["(\\d{4})(\\d{4})","$1 $2",["1"]],["(\\d{3})(\\d{3})(\\d{3})","$1 $2 $3",["6"]]]],AE:["971","00","(?:[4-7]\\d|9[0-689])\\d{7}|800\\d{2,9}|[2-4679]\\d{7}",[5,6,7,8,9,10,11,12],[["(\\d{3})(\\d{2,9})","$1 $2",["60|8"]],["(\\d)(\\d{3})(\\d{4})","$1 $2 $3",["[236]|[479][2-8]"],"0$1"],["(\\d{3})(\\d)(\\d{5})","$1 $2 $3",["[479]"]],["(\\d{2})(\\d{3})(\\d{4})","$1 $2 $3",["5"],"0$1"]],"0"],AF:["93","00","[2-7]\\d{8}",[9],[["(\\d{2})(\\d{3})(\\d{4})","$1 $2 $3",["[2-7]"],"0$1"]],"0"],AG:["1","011","(?:268|[58]\\d\\d|900)\\d{7}",[10],0,"1",0,"([457]\\d{6})$|1","268$1",0,"268"],AI:["1","011","(?:264|[58]\\d\\d|900)\\d{7}",[10],0,"1",0,"([2457]\\d{6})$|1","264$1",0,"264"],AL:["355","00","(?:700\\d\\d|900)\\d{3}|8\\d{5,7}|(?:[2-5]|6\\d)\\d{7}",[6,7,8,9],[["(\\d{3})(\\d{3,4})","$1 $2",["80|9"],"0$1"],["(\\d)(\\d{3})(\\d{4})","$1 $2 $3",["4[2-6]"],"0$1"],["(\\d{2})(\\d{3})(\\d{3})","$1 $2 $3",["[2358][2-5]|4"],"0$1"],["(\\d{3})(\\d{5})","$1 $2",["[23578]"],"0$1"],["(\\d{2})(\\d{3})(\\d{4})","$1 $2 $3",["6"],"0$1"]],"0"],AM:["374","00","(?:[1-489]\\d|55|60|77)\\d{6}",[8],[["(\\d{3})(\\d{2})(\\d{3})","$1 $2 $3",["[89]0"],"0 $1"],["(\\d{3})(\\d{5})","$1 $2",["2|3[12]"],"(0$1)"],["(\\d{2})(\\d{6})","$1 $2",["1|47"],"(0$1)"],["(\\d{2})(\\d{6})","$1 $2",["[3-9]"],"0$1"]],"0"],AO:["244","00","[29]\\d{8}",[9],[["(\\d{3})(\\d{3})(\\d{3})","$1 $2 $3",["[29]"]]]],AR:["54","00","(?:11|[89]\\d\\d)\\d{8}|[2368]\\d{9}",[10,11],[["(\\d{4})(\\d{2})(\\d{4})","$1 $2-$3",["2(?:2[024-9]|3[0-59]|47|6[245]|9[02-8])|3(?:3[28]|4[03-9]|5[2-46-8]|7[1-578]|8[2-9])","2(?:[23]02|6(?:[25]|4[6-8])|9(?:[02356]|4[02568]|72|8[23]))|3(?:3[28]|4(?:[04679]|3[5-8]|5[4-68]|8[2379])|5(?:[2467]|3[237]|8[2-5])|7[1-578]|8(?:[2469]|3[2578]|5[4-8]|7[36-8]|8[5-8]))|2(?:2[24-9]|3[1-59]|47)","2(?:[23]02|6(?:[25]|4(?:64|[78]))|9(?:[02356]|4(?:[0268]|5[2-6])|72|8[23]))|3(?:3[28]|4(?:[04679]|3[78]|5(?:4[46]|8)|8[2379])|5(?:[2467]|3[237]|8[23])|7[1-578]|8(?:[2469]|3[278]|5[56][46]|86[3-6]))|2(?:2[24-9]|3[1-59]|47)|38(?:[58][78]|7[378])|3(?:4[35][56]|58[45]|8(?:[38]5|54|76))[4-6]","2(?:[23]02|6(?:[25]|4(?:64|[78]))|9(?:[02356]|4(?:[0268]|5[2-6])|72|8[23]))|3(?:3[28]|4(?:[04679]|3(?:5(?:4[0-25689]|[56])|[78])|58|8[2379])|5(?:[2467]|3[237]|8(?:[23]|4(?:[45]|60)|5(?:4[0-39]|5|64)))|7[1-578]|8(?:[2469]|3[278]|54(?:4|5[13-7]|6[89])|86[3-6]))|2(?:2[24-9]|3[1-59]|47)|38(?:[58][78]|7[378])|3(?:454|85[56])[46]|3(?:4(?:36|5[56])|8(?:[38]5|76))[4-6]"],"0$1",1],["(\\d{2})(\\d{4})(\\d{4})","$1 $2-$3",["1"],"0$1",1],["(\\d{3})(\\d{3})(\\d{4})","$1-$2-$3",["[68]"],"0$1"],["(\\d{3})(\\d{3})(\\d{4})","$1 $2-$3",["[23]"],"0$1",1],["(\\d)(\\d{4})(\\d{2})(\\d{4})","$2 15-$3-$4",["9(?:2[2-469]|3[3-578])","9(?:2(?:2[024-9]|3[0-59]|47|6[245]|9[02-8])|3(?:3[28]|4[03-9]|5[2-46-8]|7[1-578]|8[2-9]))","9(?:2(?:[23]02|6(?:[25]|4[6-8])|9(?:[02356]|4[02568]|72|8[23]))|3(?:3[28]|4(?:[04679]|3[5-8]|5[4-68]|8[2379])|5(?:[2467]|3[237]|8[2-5])|7[1-578]|8(?:[2469]|3[2578]|5[4-8]|7[36-8]|8[5-8])))|92(?:2[24-9]|3[1-59]|47)","9(?:2(?:[23]02|6(?:[25]|4(?:64|[78]))|9(?:[02356]|4(?:[0268]|5[2-6])|72|8[23]))|3(?:3[28]|4(?:[04679]|3[78]|5(?:4[46]|8)|8[2379])|5(?:[2467]|3[237]|8[23])|7[1-578]|8(?:[2469]|3[278]|5(?:[56][46]|[78])|7[378]|8(?:6[3-6]|[78]))))|92(?:2[24-9]|3[1-59]|47)|93(?:4[35][56]|58[45]|8(?:[38]5|54|76))[4-6]","9(?:2(?:[23]02|6(?:[25]|4(?:64|[78]))|9(?:[02356]|4(?:[0268]|5[2-6])|72|8[23]))|3(?:3[28]|4(?:[04679]|3(?:5(?:4[0-25689]|[56])|[78])|5(?:4[46]|8)|8[2379])|5(?:[2467]|3[237]|8(?:[23]|4(?:[45]|60)|5(?:4[0-39]|5|64)))|7[1-578]|8(?:[2469]|3[278]|5(?:4(?:4|5[13-7]|6[89])|[56][46]|[78])|7[378]|8(?:6[3-6]|[78]))))|92(?:2[24-9]|3[1-59]|47)|93(?:4(?:36|5[56])|8(?:[38]5|76))[4-6]"],"0$1",0,"$1 $2 $3-$4"],["(\\d)(\\d{2})(\\d{4})(\\d{4})","$2 15-$3-$4",["91"],"0$1",0,"$1 $2 $3-$4"],["(\\d{3})(\\d{3})(\\d{5})","$1-$2-$3",["8"],"0$1"],["(\\d)(\\d{3})(\\d{3})(\\d{4})","$2 15-$3-$4",["9"],"0$1",0,"$1 $2 $3-$4"]],"0",0,"0?(?:(11|2(?:2(?:02?|[13]|2[13-79]|4[1-6]|5[2457]|6[124-8]|7[1-4]|8[13-6]|9[1267])|3(?:02?|1[467]|2[03-6]|3[13-8]|[49][2-6]|5[2-8]|[67])|4(?:7[3-578]|9)|6(?:[0136]|2[24-6]|4[6-8]?|5[15-8])|80|9(?:0[1-3]|[19]|2\\d|3[1-6]|4[02568]?|5[2-4]|6[2-46]|72?|8[23]?))|3(?:3(?:2[79]|6|8[2578])|4(?:0[0-24-9]|[12]|3[5-8]?|4[24-7]|5[4-68]?|6[02-9]|7[126]|8[2379]?|9[1-36-8])|5(?:1|2[1245]|3[237]?|4[1-46-9]|6[2-4]|7[1-6]|8[2-5]?)|6[24]|7(?:[069]|1[1568]|2[15]|3[145]|4[13]|5[14-8]|7[2-57]|8[126])|8(?:[01]|2[15-7]|3[2578]?|4[13-6]|5[4-8]?|6[1-357-9]|7[36-8]?|8[5-8]?|9[124])))15)?","9$1"],AS:["1","011","(?:[58]\\d\\d|684|900)\\d{7}",[10],0,"1",0,"([267]\\d{6})$|1","684$1",0,"684"],AT:["43","00","1\\d{3,12}|2\\d{6,12}|43(?:2\\d{4,5}|[3467]\\d{4}|5[02-9]\\d{3,9}|8\\d{4,6}|9\\d{4,7})|5\\d{4,12}|8\\d{7,12}|9\\d{8,12}|(?:[367]\\d|4[0-24-9])\\d{4,11}",[4,5,6,7,8,9,10,11,12,13],[["(\\d)(\\d{3,12})","$1 $2",["1(?:11|[2-9])"],"0$1"],["(\\d{3})(\\d{2})","$1 $2",["517"],"0$1"],["(\\d{2})(\\d{3,5})","$1 $2",["5[079]"],"0$1"],["(\\d{3})(\\d{3,10})","$1 $2",["(?:31|4)6|51|6(?:48|5[0-3579]|[6-9])|7(?:20|32|8)|[89]","(?:31|4)6|51|6(?:485|5[0-3579]|[6-9])|7(?:20|32|8)|[89]"],"0$1"],["(\\d{4})(\\d{3,9})","$1 $2",["[2-467]|5[2-6]"],"0$1"],["(\\d{2})(\\d{3})(\\d{3,4})","$1 $2 $3",["5"],"0$1"],["(\\d{2})(\\d{4})(\\d{4,7})","$1 $2 $3",["5"],"0$1"]],"0"],AU:["61","001[14-689]|14(?:1[14]|34|4[17]|[56]6|7[47]|88)0011","1(?:[0-79]\\d{7}(?:\\d(?:\\d{2})?)?|8[0-24-9]\\d{7})|[2-478]\\d{8}|1\\d{4,7}",[5,6,7,8,9,10,12],[["(\\d{2})(\\d{3,4})","$1 $2",["16"],"0$1"],["(\\d{2})(\\d{3})(\\d{2,4})","$1 $2 $3",["16"],"0$1"],["(\\d{3})(\\d{3})(\\d{3})","$1 $2 $3",["14|4"],"0$1"],["(\\d)(\\d{4})(\\d{4})","$1 $2 $3",["[2378]"],"(0$1)"],["(\\d{4})(\\d{3})(\\d{3})","$1 $2 $3",["1(?:30|[89])"]]],"0",0,"(183[12])|0",0,0,0,[["(?:(?:241|349)0\\d\\d|8(?:51(?:0(?:0[03-9]|[12479]\\d|3[2-9]|5[0-8]|6[1-9]|8[0-7])|1(?:[0235689]\\d|1[0-69]|4[0-589]|7[0-47-9])|2(?:0[0-79]|[18][13579]|2[14-9]|3[0-46-9]|[4-6]\\d|7[89]|9[0-4])|[34]\\d\\d)|91(?:(?:[0-58]\\d|6[0135-9])\\d|7(?:0[0-24-9]|[1-9]\\d)|9(?:[0-46-9]\\d|5[0-79]))))\\d{3}|(?:2(?:[0-26-9]\\d|3[0-8]|4[02-9]|5[0135-9])|3(?:[0-3589]\\d|4[0-578]|6[1-9]|7[0-35-9])|7(?:[013-57-9]\\d|2[0-8])|8(?:55|6[0-8]|[78]\\d|9[02-9]))\\d{6}",[9]],["4(?:79[01]|83[0-36-9]|9(?:5[0-3]|6[0-4]))\\d{5}|4(?:[0-36]\\d|4[047-9]|[58][0-24-9]|7[02-8]|9[0-47-9])\\d{6}",[9]],["180(?:0\\d{3}|2)\\d{3}",[7,10]],["190[0-26]\\d{6}",[10]],0,0,0,["163\\d{2,6}",[5,6,7,8,9]],["14(?:5(?:1[0458]|[23][458])|71\\d)\\d{4}",[9]],["13(?:00\\d{6}(?:\\d{2})?|45[0-4]\\d{3})|13\\d{4}",[6,8,10,12]]],"0011"],AW:["297","00","(?:[25-79]\\d\\d|800)\\d{4}",[7],[["(\\d{3})(\\d{4})","$1 $2",["[25-9]"]]]],AX:["358","00|99(?:[01469]|5(?:[14]1|3[23]|5[59]|77|88|9[09]))","2\\d{4,9}|35\\d{4,5}|(?:60\\d\\d|800)\\d{4,6}|7\\d{5,11}|(?:[14]\\d|3[0-46-9]|50)\\d{4,8}",[5,6,7,8,9,10,11,12],0,"0",0,0,0,0,"18",0,"00"],AZ:["994","00","365\\d{6}|(?:[124579]\\d|60|88)\\d{7}",[9],[["(\\d{3})(\\d{2})(\\d{2})(\\d{2})","$1 $2 $3 $4",["90"],"0$1"],["(\\d{2})(\\d{3})(\\d{2})(\\d{2})","$1 $2 $3 $4",["1[28]|2|365|46","1[28]|2|365[45]|46","1[28]|2|365(?:4|5[02])|46"],"(0$1)"],["(\\d{2})(\\d{3})(\\d{2})(\\d{2})","$1 $2 $3 $4",["[13-9]"],"0$1"]],"0"],BA:["387","00","6\\d{8}|(?:[35689]\\d|49|70)\\d{6}",[8,9],[["(\\d{2})(\\d{3})(\\d{3})","$1 $2 $3",["6[1-3]|[7-9]"],"0$1"],["(\\d{2})(\\d{3})(\\d{3})","$1 $2-$3",["[3-5]|6[56]"],"0$1"],["(\\d{2})(\\d{2})(\\d{2})(\\d{3})","$1 $2 $3 $4",["6"],"0$1"]],"0"],BB:["1","011","(?:246|[58]\\d\\d|900)\\d{7}",[10],0,"1",0,"([2-9]\\d{6})$|1","246$1",0,"246"],BD:["880","00","[1-469]\\d{9}|8[0-79]\\d{7,8}|[2-79]\\d{8}|[2-9]\\d{7}|[3-9]\\d{6}|[57-9]\\d{5}",[6,7,8,9,10],[["(\\d{2})(\\d{4,6})","$1-$2",["31[5-8]|[459]1"],"0$1"],["(\\d{3})(\\d{3,7})","$1-$2",["3(?:[67]|8[013-9])|4(?:6[168]|7|[89][18])|5(?:6[128]|9)|6(?:[15]|28)|7[2-589]|8(?:0[014-9]|[12])|9[358]|(?:3[2-5]|4[235]|5[2-578]|6[0389]|76|8[3-7]|9[24])1|(?:44|66)[01346-9]"],"0$1"],["(\\d{4})(\\d{3,6})","$1-$2",["[13-9]|2[23]"],"0$1"],["(\\d)(\\d{7,8})","$1-$2",["2"],"0$1"]],"0"],BE:["32","00","4\\d{8}|[1-9]\\d{7}",[8,9],[["(\\d{3})(\\d{2})(\\d{3})","$1 $2 $3",["(?:80|9)0"],"0$1"],["(\\d)(\\d{3})(\\d{2})(\\d{2})","$1 $2 $3 $4",["[239]|4[23]"],"0$1"],["(\\d{2})(\\d{2})(\\d{2})(\\d{2})","$1 $2 $3 $4",["[15-8]"],"0$1"],["(\\d{3})(\\d{2})(\\d{2})(\\d{2})","$1 $2 $3 $4",["4"],"0$1"]],"0"],BF:["226","00","[024-7]\\d{7}",[8],[["(\\d{2})(\\d{2})(\\d{2})(\\d{2})","$1 $2 $3 $4",["[024-7]"]]]],BG:["359","00","00800\\d{7}|[2-7]\\d{6,7}|[89]\\d{6,8}|2\\d{5}",[6,7,8,9,12],[["(\\d)(\\d)(\\d{2})(\\d{2})","$1 $2 $3 $4",["2"],"0$1"],["(\\d{3})(\\d{4})","$1 $2",["43[1-6]|70[1-9]"],"0$1"],["(\\d)(\\d{3})(\\d{3,4})","$1 $2 $3",["2"],"0$1"],["(\\d{2})(\\d{3})(\\d{2,3})","$1 $2 $3",["[356]|4[124-7]|7[1-9]|8[1-6]|9[1-7]"],"0$1"],["(\\d{3})(\\d{2})(\\d{3})","$1 $2 $3",["(?:70|8)0"],"0$1"],["(\\d{3})(\\d{3})(\\d{2})","$1 $2 $3",["43[1-7]|7"],"0$1"],["(\\d{2})(\\d{3})(\\d{3,4})","$1 $2 $3",["[48]|9[08]"],"0$1"],["(\\d{3})(\\d{3})(\\d{3})","$1 $2 $3",["9"],"0$1"]],"0"],BH:["973","00","[136-9]\\d{7}",[8],[["(\\d{4})(\\d{4})","$1 $2",["[13679]|8[02-4679]"]]]],BI:["257","00","(?:[267]\\d|31)\\d{6}",[8],[["(\\d{2})(\\d{2})(\\d{2})(\\d{2})","$1 $2 $3 $4",["[2367]"]]]],BJ:["229","00","01\\d{8}",[10],[["(\\d{2})(\\d{2})(\\d{2})(\\d{2})(\\d{2})","$1 $2 $3 $4 $5",["0"]]]],BL:["590","00","7090\\d{5}|(?:[56]9|[89]\\d)\\d{7}",[9],0,"0",0,0,0,0,0,[["(?:59(?:0(?:[0-589]\\d|6[0-689]|7[07-9])|87\\d)|80[6-9]\\d\\d)\\d{4}"],["(?:69(?:0\\d\\d|1(?:2[2-9]|3[0-5]))|7090[0-4])\\d{4}"],["80[0-5]\\d{6}"],["8[129]\\d{7}"],0,0,0,0,["9(?:(?:39[5-7]|76[018])\\d|475[0-6])\\d{4}"]]],BM:["1","011","(?:441|[58]\\d\\d|900)\\d{7}",[10],0,"1",0,"([2-9]\\d{6})$|1","441$1",0,"441"],BN:["673","00","[2-578]\\d{6}",[7],[["(\\d{3})(\\d{4})","$1 $2",["[2-578]"]]]],BO:["591","00(?:1\\d)?","(?:[2-7]\\d\\d|8001)\\d{5}",[8,9],[["(\\d)(\\d{7})","$1 $2",["[23]|4[46]|50"]],["(\\d{8})","$1",["[5-7]"]],["(\\d{3})(\\d{2})(\\d{4})","$1 $2 $3",["8"]]],"0",0,"0(1\\d)?"],BQ:["599","00","(?:[34]1|7\\d)\\d{5}",[7],0,0,0,0,0,0,"[347]"],BR:["55","00(?:1[245]|2[1-35]|31|4[13]|[56]5|99)","[1-467]\\d{9,10}|55[1-46-9]\\d{8}|[34]\\d{7}|55\\d{7,8}|(?:5[0-46-9]|[89]\\d)\\d{7,9}",[8,9,10,11],[["(\\d{4})(\\d{4})","$1-$2",["300|4(?:0[02]|37|86)","300|4(?:0(?:0|20)|370|864)"]],["(\\d{3})(\\d{2,3})(\\d{4})","$1 $2 $3",["(?:[358]|90)0"],"0$1"],["(\\d{2})(\\d{4})(\\d{4})","$1 $2-$3",["(?:[14689][1-9]|2[12478]|3[1-578]|5[13-5]|7[13-579])[2-57]"],"($1)"],["(\\d{2})(\\d{5})(\\d{4})","$1 $2-$3",["[16][1-9]|[2-57-9]"],"($1)"]],"0",0,"(?:0|90)(?:(1[245]|2[1-35]|31|4[13]|[56]5|99)(\\d{10,11}))?","$2"],BS:["1","011","(?:242|[58]\\d\\d|900)\\d{7}",[10],0,"1",0,"([3-8]\\d{6})$|1","242$1",0,"242"],BT:["975","00","[178]\\d{7}|[2-8]\\d{6}",[7,8],[["(\\d)(\\d{3})(\\d{3})","$1 $2 $3",["[2-6]|7[246]|8[2-4]"]],["(\\d{2})(\\d{2})(\\d{2})(\\d{2})","$1 $2 $3 $4",["1[67]|[78]"]]]],BW:["267","00","90\\d{5}|(?:0800|[2-6]|(?:7|800)\\d)\\d{6}",[7,8,10],[["(\\d{2})(\\d{5})","$1 $2",["90"]],["(\\d{3})(\\d{4})","$1 $2",["[2-6]"]],["(\\d{2})(\\d{3})(\\d{3})","$1 $2 $3",["7"]],["(\\d{4})(\\d{3})(\\d{3})","$1 $2 $3",["0"]],["(\\d{3})(\\d{4})(\\d{3})","$1 $2 $3",["8"]]]],BY:["375","810","(?:[12]\\d|33|44|902)\\d{7}|8(?:0[0-79]\\d{5,7}|[1-7]\\d{9})|8(?:1[0-489]|[5-79]\\d)\\d{7}|8[1-79]\\d{6,7}|8[0-79]\\d{5}|8\\d{5}",[6,7,8,9,10,11],[["(\\d{3})(\\d{3})","$1 $2",["800"],"8 $1"],["(\\d{3})(\\d{2})(\\d{2,4})","$1 $2 $3",["800"],"8 $1"],["(\\d{4})(\\d{2})(\\d{3})","$1 $2-$3",["1(?:5[169]|6[3-5]|7[179])|2(?:1[35]|2[34]|3[3-5])","1(?:5[169]|6(?:3[1-3]|4|5[125])|7(?:1[3-9]|7[0-24-6]|9[2-7]))|2(?:1[35]|2[34]|3[3-5])"],"8 0$1"],["(\\d{3})(\\d{2})(\\d{2})(\\d{2})","$1 $2-$3-$4",["1(?:[56]|7[467])|2[1-3]"],"8 0$1"],["(\\d{2})(\\d{3})(\\d{2})(\\d{2})","$1 $2-$3-$4",["[1-4]"],"8 0$1"],["(\\d{3})(\\d{3,4})(\\d{4})","$1 $2 $3",["[89]"],"8 $1"]],"8",0,"0|80?",0,0,0,0,"8~10"],BZ:["501","00","(?:0800\\d|[2-8])\\d{6}",[7,11],[["(\\d{3})(\\d{4})","$1-$2",["[2-8]"]],["(\\d)(\\d{3})(\\d{4})(\\d{3})","$1-$2-$3-$4",["0"]]]],CA:["1","011","[2-9]\\d{9}|3\\d{6}",[7,10],0,"1",0,0,0,0,0,[["(?:2(?:04|[23]6|[48]9|5[07]|[67]3)|3(?:06|43|54|6[578]|82)|4(?:03|1[68]|[26]8|3[178]|50|74)|5(?:06|1[49]|48|79|8[147])|6(?:04|[18]3|39|47|72)|7(?:0[59]|42|53|78|8[02])|8(?:[06]7|19|25|7[39])|9(?:0[25]|42))[2-9]\\d{6}",[10]],["",[10]],["8(?:00|33|44|55|66|77|88)[2-9]\\d{6}",[10]],["900[2-9]\\d{6}",[10]],["52(?:3(?:[2-46-9][02-9]\\d|5(?:[02-46-9]\\d|5[0-46-9]))|4(?:[2-478][02-9]\\d|5(?:[034]\\d|2[024-9]|5[0-46-9])|6(?:0[1-9]|[2-9]\\d)|9(?:[05-9]\\d|2[0-5]|49)))\\d{4}|52[34][2-9]1[02-9]\\d{4}|(?:5(?:2[125-9]|3[23]|44|66|77|88)|6(?:22|33))[2-9]\\d{6}",[10]],0,["310\\d{4}",[7]],0,["600[2-9]\\d{6}",[10]]]],CC:["61","001[14-689]|14(?:1[14]|34|4[17]|[56]6|7[47]|88)0011","1(?:[0-79]\\d{8}(?:\\d{2})?|8[0-24-9]\\d{7})|[148]\\d{8}|1\\d{5,7}",[6,7,8,9,10,12],0,"0",0,"([59]\\d{7})$|0","8$1",0,0,[["8(?:51(?:0(?:02|31|60|89)|1(?:18|76)|223)|91(?:0(?:1[0-2]|29)|1(?:[28]2|50|79)|2(?:10|64)|3(?:[06]8|22)|4[29]8|62\\d|70[23]|959))\\d{3}",[9]],["4(?:79[01]|83[0-36-9]|9(?:5[0-3]|6[0-4]))\\d{5}|4(?:[0-36]\\d|4[047-9]|[58][0-24-9]|7[02-8]|9[0-47-9])\\d{6}",[9]],["180(?:0\\d{3}|2)\\d{3}",[7,10]],["190[0-26]\\d{6}",[10]],0,0,0,0,["14(?:5(?:1[0458]|[23][458])|71\\d)\\d{4}",[9]],["13(?:00\\d{6}(?:\\d{2})?|45[0-4]\\d{3})|13\\d{4}",[6,8,10,12]]],"0011"],CD:["243","00","(?:(?:[189]|5\\d)\\d|2)\\d{7}|[1-68]\\d{6}",[7,8,9,10],[["(\\d{2})(\\d{2})(\\d{3})","$1 $2 $3",["88"],"0$1"],["(\\d{2})(\\d{5})","$1 $2",["[1-6]"],"0$1"],["(\\d{2})(\\d{2})(\\d{4})","$1 $2 $3",["2"],"0$1"],["(\\d{2})(\\d{3})(\\d{4})","$1 $2 $3",["1"],"0$1"],["(\\d{3})(\\d{3})(\\d{3})","$1 $2 $3",["[89]"],"0$1"],["(\\d{2})(\\d{2})(\\d{3})(\\d{3})","$1 $2 $3 $4",["5"],"0$1"]],"0"],CF:["236","00","8776\\d{4}|(?:[27]\\d|61)\\d{6}",[8],[["(\\d{2})(\\d{2})(\\d{2})(\\d{2})","$1 $2 $3 $4",["[26-8]"]]]],CG:["242","00","222\\d{6}|(?:0\\d|80)\\d{7}",[9],[["(\\d)(\\d{4})(\\d{4})","$1 $2 $3",["8"]],["(\\d{2})(\\d{3})(\\d{4})","$1 $2 $3",["[02]"]]]],CH:["41","00","8\\d{11}|[2-9]\\d{8}",[9,12],[["(\\d{3})(\\d{3})(\\d{3})","$1 $2 $3",["8[047]|90"],"0$1"],["(\\d{2})(\\d{3})(\\d{2})(\\d{2})","$1 $2 $3 $4",["[2-79]|81"],"0$1"],["(\\d{3})(\\d{2})(\\d{3})(\\d{2})(\\d{2})","$1 $2 $3 $4 $5",["8"],"0$1"]],"0"],CI:["225","00","[02]\\d{9}",[10],[["(\\d{2})(\\d{2})(\\d)(\\d{5})","$1 $2 $3 $4",["2"]],["(\\d{2})(\\d{2})(\\d{2})(\\d{4})","$1 $2 $3 $4",["0"]]]],CK:["682","00","[2-578]\\d{4}",[5],[["(\\d{2})(\\d{3})","$1 $2",["[2-578]"]]]],CL:["56","(?:0|1(?:1[0-69]|2[02-5]|5[13-58]|69|7[0167]|8[018]))0","12300\\d{6}|6\\d{9,10}|[2-9]\\d{8}",[9,10,11],[["(\\d{5})(\\d{4})","$1 $2",["219","2196"],"($1)"],["(\\d{3})(\\d{3})(\\d{3})","$1 $2 $3",["60|809"]],["(\\d{2})(\\d{3})(\\d{4})","$1 $2 $3",["44"]],["(\\d)(\\d{4})(\\d{4})","$1 $2 $3",["2[1-36]"],"($1)"],["(\\d)(\\d{4})(\\d{4})","$1 $2 $3",["9(?:10|[2-9])"]],["(\\d{2})(\\d{3})(\\d{4})","$1 $2 $3",["3[2-5]|[47]|5[1-3578]|6[13-57]|8(?:0[1-8]|[1-9])"],"($1)"],["(\\d{3})(\\d{3})(\\d{3,4})","$1 $2 $3",["60|8"]],["(\\d{4})(\\d{3})(\\d{4})","$1 $2 $3",["1"]],["(\\d{3})(\\d{3})(\\d{2})(\\d{3})","$1 $2 $3 $4",["60"]]]],CM:["237","00","[26]\\d{8}|88\\d{6,7}",[8,9],[["(\\d{2})(\\d{2})(\\d{2})(\\d{2})","$1 $2 $3 $4",["88"]],["(\\d)(\\d{2})(\\d{2})(\\d{2})(\\d{2})","$1 $2 $3 $4 $5",["[26]|88"]]]],CN:["86","00|1(?:[12]\\d|79)\\d\\d00","(?:(?:1[03-689]|2\\d)\\d\\d|6)\\d{8}|1\\d{10}|[126]\\d{6}(?:\\d(?:\\d{2})?)?|86\\d{5,6}|(?:[3-579]\\d|8[0-57-9])\\d{5,9}",[7,8,9,10,11,12],[["(\\d{2})(\\d{5})","$1 $2",["101","1010","10100"],"0$1"],["(\\d{2})(\\d{5,6})","$1 $2",["(?:10|2[0-57-9])[19]|3(?:[15]|35|49|9[1-68])|4(?:1[125-9]|2[179]|[35][1-9]|6[47-9]|7|8[23])|5(?:[1357]|2[37]|4[36]|6[1-46]|80|9[1-9])|6(?:3[1-35]|6[0238]|9[12])|7(?:01|[1579]|2[248]|3[014-9]|4[3-6]|6[023689])|8(?:1[236-8]|2[5-7]|[37]|5[14-9]|8[36-8]|9[1-8])|9(?:0[1-3689]|1[1-79]|3|4[13]|5[1-5]|9[0-35-9])|[39]7[0-79]","10(?:12|9[56])|2[0-57-9](?:1[02]|9[56])|(?:3(?:[15]\\d|35|49|7[0-79]|9[1-68])|4(?:1[125-9]|2[179]|[35][1-9]|6[47-9]|7\\d|8[23])|5(?:[1357]\\d|2[37]|4[36]|6[1-46]|80|9[1-9])|6(?:3[1-35]|6[0238]|9[12])|7(?:01|[1579]\\d|2[248]|3[014-9]|4[3-6]|6[023689])|8(?:1[236-8]|2[5-7]|[37]\\d|5[14-9]|8[36-8]|9[1-8])|9(?:0[1-3689]|1[1-79]|3\\d|4[13]|5[1-5]|7[0-79]|9[0-35-9]))1","10(?:123|9[56])|2[0-57-9](?:1(?:00|23)|9[56])|(?:3(?:[15]\\d|35|49|7[0-79]|9[1-68])|4(?:1[125-9]|2[179]|[35][1-9]|6[47-9]|7\\d|8[23])|5(?:[1357]\\d|2[37]|4[36]|6[1-46]|80|9[1-9])|6(?:3[1-35]|6[0238]|9[12])|7(?:01|[1579]\\d|2[248]|3[014-9]|4[3-6]|6[023689])|8(?:1[236-8]|2[5-7]|[37]\\d|5[14-9]|8[36-8]|9[1-8])|9(?:0[1-3689]|1[1-79]|3\\d|4[13]|5[1-5]|7[0-79]|9[0-35-9]))12","10(?:123|9[56])|2[0-57-9](?:1(?:00|23)|9[56])|(?:3(?:[15]\\d|35|49|7[0-79]|9[1-68])|4(?:1[125-9]|2[179]|[35][1-9]|6[47-9]|7\\d|8[23])|5(?:[1357]\\d|2[37]|4[36]|6[1-46]|80|9[1-9])|6(?:3[1-35]|6[0238]|9[12])|7(?:01|[1579]\\d|2[248]|3[014-9]|4[3-6]|6[023689])|8(?:1[236-8]|2[5-7]|[37]\\d|5[14-9]|8[36-8]|9[1-8])|9(?:0[1-3689]|1[1-79]|3\\d|4[13]|5[1-5]|7[0-79]|9[0-35-9]))123"],"0$1"],["(\\d{4})(\\d{4})","$1 $2",["101","1010"]],["(\\d{3})(\\d{5,6})","$1 $2",["3(?:[15]|35|49|7[0-79]|9[1-68])|4(?:1[125-9]|2[179]|[35][1-9]|6[47-9]|7|8[23])|5(?:[1357]|2[37]|4[36]|6[1-46]|80|9[1-9])|6(?:3[1-35]|6[0238]|9[12])|7(?:01|[1579]|2[248]|3[014-9]|4[3-6]|6[023689])|8(?:1[236-8]|2[5-7]|[37]|5[14-9]|8[36-8]|9[1-8])|9(?:0[1-3689]|1[1-79]|[379]|4[13]|5[1-5])","(?:3(?:[15]\\d|35|49|7[0-79]|9[1-68])|4(?:1[125-9]|2[179]|[35][1-9]|6[47-9]|7\\d|8[23])|5(?:[1357]\\d|2[37]|4[36]|6[1-46]|80|9[1-9])|6(?:3[1-35]|6[0238]|9[12])|7(?:01|[1579]\\d|2[248]|3[014-9]|4[3-6]|6[023689])|8(?:1[236-8]|2[5-7]|[37]\\d|5[14-9]|8[36-8]|9[1-8])|9(?:0[1-3689]|1[1-79]|[379]\\d|4[13]|5[1-5]))[19]","(?:3(?:[15]\\d|35|49|7[0-79]|9[1-68])|4(?:1[125-9]|2[179]|[35][1-9]|6[47-9]|7\\d|8[23])|5(?:[1357]\\d|2[37]|4[36]|6[1-46]|80|9[1-9])|6(?:3[1-35]|6[0238]|9[12])|7(?:01|[1579]\\d|2[248]|3[014-9]|4[3-6]|6[023689])|8(?:1[236-8]|2[5-7]|[37]\\d|5[14-9]|8[36-8]|9[1-8])|9(?:0[1-3689]|1[1-79]|[379]\\d|4[13]|5[1-5]))(?:10|9[56])","(?:3(?:[15]\\d|35|49|7[0-79]|9[1-68])|4(?:1[125-9]|2[179]|[35][1-9]|6[47-9]|7\\d|8[23])|5(?:[1357]\\d|2[37]|4[36]|6[1-46]|80|9[1-9])|6(?:3[1-35]|6[0238]|9[12])|7(?:01|[1579]\\d|2[248]|3[014-9]|4[3-6]|6[023689])|8(?:1[236-8]|2[5-7]|[37]\\d|5[14-9]|8[36-8]|9[1-8])|9(?:0[1-3689]|1[1-79]|[379]\\d|4[13]|5[1-5]))(?:100|9[56])"],"0$1"],["(\\d{3})(\\d{3})(\\d{4})","$1 $2 $3",["[48]0"]],["(\\d{2})(\\d{4})(\\d{4})","$1 $2 $3",["10|2(?:[02-57-9]|1[1-9])","10|2(?:[02-57-9]|1[1-9])","10[0-79]|2(?:[02-57-9]|1[1-79])|(?:10|21)8(?:0[1-9]|[1-9])"],"0$1",1],["(\\d{3})(\\d{3})(\\d{4})","$1 $2 $3",["3(?:[3-59]|7[02-6])|4(?:1[25-9]|[26-8]|3[3-9]|5[2-9])|5(?:3[03-9]|[468]|7[028]|9[2-46-9])|6|7(?:[0-247]|3[04-9]|5[0-4689]|6[2368])|8(?:[1-358]|9[1-7])|9(?:[013479]|5[1-5])|(?:31|55|79|87)[02-9]"],"0$1",1],["(\\d{3})(\\d{7,8})","$1 $2",["9"]],["(\\d{3})(\\d{4})(\\d{4})","$1 $2 $3",["[3-578]"],"0$1",1],["(\\d{3})(\\d{4})(\\d{4})","$1 $2 $3",["1[3-9]"]],["(\\d{2})(\\d{3})(\\d{3})(\\d{4})","$1 $2 $3 $4",["[12]"],"0$1",1]],"0",0,"(1(?:[12]\\d|79)\\d\\d)|0",0,0,0,0,"00"],CO:["57","00(?:4(?:[14]4|56)|[579])","(?:46|60\\d\\d)\\d{6}|(?:1\\d|[39])\\d{9}",[8,10,11],[["(\\d{4})(\\d{4})","$1 $2",["46"]],["(\\d{3})(\\d{7})","$1 $2",["6|90"],"($1)"],["(\\d{3})(\\d{7})","$1 $2",["3[0-357]|94"]],["(\\d)(\\d{3})(\\d{7})","$1-$2-$3",["1"],"0$1",0,"$1 $2 $3"]],"0",0,"0([3579]|4(?:[14]4|56))?"],CR:["506","00","(?:8\\d|90)\\d{8}|(?:[24-8]\\d{3}|3005)\\d{4}",[8,10],[["(\\d{4})(\\d{4})","$1 $2",["[2-7]|8[3-9]"]],["(\\d{3})(\\d{3})(\\d{4})","$1-$2-$3",["[89]"]]],0,0,"(19(?:0[01589]|1[129]|20|5[45]|6[56]|75|88|99))"],CU:["53","119","(?:[2-7]|8\\d\\d)\\d{7}|[2-47]\\d{6}|[34]\\d{5}",[6,7,8,10],[["(\\d{2})(\\d{4,6})","$1 $2",["2[1-4]|[34]"],"(0$1)"],["(\\d)(\\d{6,7})","$1 $2",["7"],"(0$1)"],["(\\d)(\\d{7})","$1 $2",["[56]"],"0$1"],["(\\d{3})(\\d{7})","$1 $2",["8"],"0$1"]],"0"],CV:["238","0","(?:[2-59]\\d\\d|800)\\d{4}",[7],[["(\\d{3})(\\d{2})(\\d{2})","$1 $2 $3",["[2-589]"]]]],CW:["599","00","(?:[34]1|60|(?:7|9\\d)\\d)\\d{5}",[7,8],[["(\\d{3})(\\d{4})","$1 $2",["[3467]"]],["(\\d)(\\d{3})(\\d{4})","$1 $2 $3",["9[4-8]"]]],0,0,0,0,0,"[69]"],CX:["61","001[14-689]|14(?:1[14]|34|4[17]|[56]6|7[47]|88)0011","1(?:[0-79]\\d{8}(?:\\d{2})?|8[0-24-9]\\d{7})|[148]\\d{8}|1\\d{5,7}",[6,7,8,9,10,12],0,"0",0,"([59]\\d{7})$|0","8$1",0,0,[["8(?:51(?:0(?:01|30|59|88)|1(?:17|46|75)|2(?:22|35))|91(?:00[6-9]|1(?:[28]1|49|78)|2(?:09|63)|3(?:12|26|75)|4(?:56|97)|64\\d|7(?:0[01]|1[0-2])|958))\\d{3}",[9]],["4(?:79[01]|83[0-36-9]|9(?:5[0-3]|6[0-4]))\\d{5}|4(?:[0-36]\\d|4[047-9]|[58][0-24-9]|7[02-8]|9[0-47-9])\\d{6}",[9]],["180(?:0\\d{3}|2)\\d{3}",[7,10]],["190[0-26]\\d{6}",[10]],0,0,0,0,["14(?:5(?:1[0458]|[23][458])|71\\d)\\d{4}",[9]],["13(?:00\\d{6}(?:\\d{2})?|45[0-4]\\d{3})|13\\d{4}",[6,8,10,12]]],"0011"],CY:["357","00","(?:[279]\\d|[58]0)\\d{6}",[8],[["(\\d{2})(\\d{6})","$1 $2",["[257-9]"]]]],CZ:["420","00","(?:[2-578]\\d|60)\\d{7}|9\\d{8,11}",[9,10,11,12],[["(\\d{3})(\\d{3})(\\d{3})","$1 $2 $3",["[2-8]|9[015-7]"]],["(\\d{2})(\\d{3})(\\d{3})(\\d{2})","$1 $2 $3 $4",["96"]],["(\\d{2})(\\d{3})(\\d{3})(\\d{3})","$1 $2 $3 $4",["9"]],["(\\d{3})(\\d{3})(\\d{3})(\\d{3})","$1 $2 $3 $4",["9"]]]],DE:["49","00","[2579]\\d{5,14}|490[579]\\d{1,4}|49(?:01|[34]0|69|8\\d)\\d\\d?|49(?:0[468]|37|49|60|7[089]|9\\d)\\d{1,3}|49(?:0[023]|2[024-9]|3[2-689]|7[1-7])\\d{1,8}|(?:1|[368]\\d|4[0-8])\\d{3,13}|49(?:[15]\\d|2[13]|31|[46][1-8])\\d{1,9}",[4,5,6,7,8,9,10,11,12,13,14,15],[["(\\d{2})(\\d{3,13})","$1 $2",["3[02]|40|[68]9"],"0$1"],["(\\d{3})(\\d{3,12})","$1 $2",["2(?:0[1-389]|1[124]|2[18]|3[14])|3(?:[35-9][15]|4[015])|906|(?:2[4-9]|4[2-9]|[579][1-9]|[68][1-8])1","2(?:0[1-389]|12[0-8])|3(?:[35-9][15]|4[015])|906|2(?:[13][14]|2[18])|(?:2[4-9]|4[2-9]|[579][1-9]|[68][1-8])1"],"0$1"],["(\\d{4})(\\d{2,11})","$1 $2",["[24-6]|3(?:[3569][02-46-9]|4[2-4679]|7[2-467]|8[2-46-8])|70[2-8]|8(?:0[2-9]|[1-8])|90[7-9]|[79][1-9]","[24-6]|3(?:3(?:0[1-467]|2[127-9]|3[124578]|7[1257-9]|8[1256]|9[145])|4(?:2[135]|4[13578]|9[1346])|5(?:0[14]|2[1-3589]|6[1-4]|7[13468]|8[13568])|6(?:2[1-489]|3[124-6]|6[13]|7[12579]|8[1-356]|9[135])|7(?:2[1-7]|4[145]|6[1-5]|7[1-4])|8(?:21|3[1468]|6|7[1467]|8[136])|9(?:0[12479]|2[1358]|4[134679]|6[1-9]|7[136]|8[147]|9[1468]))|70[2-8]|8(?:0[2-9]|[1-8])|90[7-9]|[79][1-9]|3[68]4[1347]|3(?:47|60)[1356]|3(?:3[46]|46|5[49])[1246]|3[4579]3[1357]"],"0$1"],["(\\d{3})(\\d{4})","$1 $2",["138"],"0$1"],["(\\d{5})(\\d{2,10})","$1 $2",["3"],"0$1"],["(\\d{3})(\\d{5,11})","$1 $2",["181"],"0$1"],["(\\d{3})(\\d)(\\d{4,10})","$1 $2 $3",["1(?:3|80)|9"],"0$1"],["(\\d{3})(\\d{7,8})","$1 $2",["1[67]"],"0$1"],["(\\d{3})(\\d{7,12})","$1 $2",["8"],"0$1"],["(\\d{5})(\\d{6})","$1 $2",["185","1850","18500"],"0$1"],["(\\d{3})(\\d{4})(\\d{4})","$1 $2 $3",["7"],"0$1"],["(\\d{4})(\\d{7})","$1 $2",["18[68]"],"0$1"],["(\\d{4})(\\d{7})","$1 $2",["15[1279]"],"0$1"],["(\\d{5})(\\d{6})","$1 $2",["15[03-68]","15(?:[0568]|3[13]|41)"],"0$1"],["(\\d{3})(\\d{8})","$1 $2",["18"],"0$1"],["(\\d{3})(\\d{2})(\\d{7,8})","$1 $2 $3",["1(?:6[023]|7)"],"0$1"],["(\\d{4})(\\d{2})(\\d{7})","$1 $2 $3",["15[279]"],"0$1"],["(\\d{3})(\\d{2})(\\d{8})","$1 $2 $3",["15"],"0$1"]],"0"],DJ:["253","00","(?:2\\d|77)\\d{6}",[8],[["(\\d{2})(\\d{2})(\\d{2})(\\d{2})","$1 $2 $3 $4",["[27]"]]]],DK:["45","00","[2-9]\\d{7}",[8],[["(\\d{2})(\\d{2})(\\d{2})(\\d{2})","$1 $2 $3 $4",["[2-9]"]]]],DM:["1","011","(?:[58]\\d\\d|767|900)\\d{7}",[10],0,"1",0,"([2-7]\\d{6})$|1","767$1",0,"767"],DO:["1","011","(?:[58]\\d\\d|900)\\d{7}",[10],0,"1",0,0,0,0,"8001|8[024]9"],DZ:["213","00","(?:[1-4]|[5-79]\\d|80)\\d{7}",[8,9],[["(\\d{2})(\\d{2})(\\d{2})(\\d{2})","$1 $2 $3 $4",["[1-4]"],"0$1"],["(\\d{2})(\\d{3})(\\d{2})(\\d{2})","$1 $2 $3 $4",["9"],"0$1"],["(\\d{3})(\\d{2})(\\d{2})(\\d{2})","$1 $2 $3 $4",["[5-8]"],"0$1"]],"0"],EC:["593","00","1\\d{9,10}|(?:[2-7]|9\\d)\\d{7}",[8,9,10,11],[["(\\d)(\\d{3})(\\d{4})","$1 $2-$3",["[2-7]"],"(0$1)",0,"$1-$2-$3"],["(\\d{2})(\\d{3})(\\d{4})","$1 $2 $3",["9"],"0$1"],["(\\d{4})(\\d{3})(\\d{3,4})","$1 $2 $3",["1"]]],"0"],EE:["372","00","8\\d{9}|[4578]\\d{7}|(?:[3-8]\\d|90)\\d{5}",[7,8,10],[["(\\d{3})(\\d{4})","$1 $2",["[369]|4[3-8]|5(?:[0-2]|4[67]|5[0-478]|6[45])|7[1-9]|88","[369]|4[3-8]|5(?:[02]|1(?:[0-8]|95)|4[67]0|5[0-478]|6(?:4[0-4]|5[1-589]))|7[1-9]|88"]],["(\\d{4})(\\d{3,4})","$1 $2",["[45]|8(?:00|[1-49])","[45]|8(?:00[1-9]|[1-49])"]],["(\\d{2})(\\d{2})(\\d{4})","$1 $2 $3",["7"]],["(\\d{4})(\\d{3})(\\d{3})","$1 $2 $3",["8"]]]],EG:["20","00","[189]\\d{8,9}|[24-6]\\d{8}|[135]\\d{7}",[8,9,10],[["(\\d)(\\d{7,8})","$1 $2",["[23]"],"0$1"],["(\\d{2})(\\d{6,7})","$1 $2",["1[35]|[4-6]|8[2468]|9[235-7]"],"0$1"],["(\\d{3})(\\d{3})(\\d{4})","$1 $2 $3",["[89]"],"0$1"],["(\\d{2})(\\d{8})","$1 $2",["1"],"0$1"]],"0"],EH:["212","00","[5-8]\\d{8}",[9],0,"0",0,0,0,0,0,[["528[89]\\d{5}"],["(?:6(?:[0-79]\\d|8[0-247-9])|7(?:[016-8]\\d|2[0-8]|3[01]|5[0-5]))\\d{6}"],["80[0-7]\\d{6}"],["89\\d{7}"],0,0,0,0,["(?:592(?:4[0-2]|93)|80[89]\\d\\d)\\d{4}"]]],ER:["291","00","[178]\\d{6}",[7],[["(\\d)(\\d{3})(\\d{3})","$1 $2 $3",["[178]"],"0$1"]],"0"],ES:["34","00","400\\d{6}|(?:51|[6-9]\\d)\\d{7}",[9],[["(\\d{3})(\\d{3})(\\d{3})","$1 $2 $3",["[89]00"]],["(\\d{3})(\\d{2})(\\d{2})(\\d{2})","$1 $2 $3 $4",["[4-9]"]]]],ET:["251","00","(?:11|[2-57-9]\\d)\\d{7}",[9],[["(\\d{2})(\\d{3})(\\d{4})","$1 $2 $3",["[1-57-9]"],"0$1"]],"0"],FI:["358","00|99(?:[01469]|5(?:[14]1|3[23]|5[59]|77|88|9[09]))","[1-35689]\\d{4}|7\\d{10,11}|(?:[124-7]\\d|3[0-46-9])\\d{8}|[1-9]\\d{5,8}",[5,6,7,8,9,10,11,12],[["(\\d{5})","$1",["20[2-59]"],"0$1"],["(\\d{3})(\\d{3,7})","$1 $2",["(?:[1-3]0|[68])0|70[07-9]"],"0$1"],["(\\d{2})(\\d{4,8})","$1 $2",["[14]|2[09]|50|7[135]"],"0$1"],["(\\d{2})(\\d{6,10})","$1 $2",["7"],"0$1"],["(\\d)(\\d{4,9})","$1 $2",["(?:19|[2568])[1-8]|3(?:0[1-9]|[1-9])|9"],"0$1"]],"0",0,0,0,0,"1[03-79]|[2-9]",0,"00"],FJ:["679","0(?:0|52)","45\\d{5}|(?:0800\\d|[235-9])\\d{6}",[7,11],[["(\\d{3})(\\d{4})","$1 $2",["[235-9]|45"]],["(\\d{4})(\\d{3})(\\d{4})","$1 $2 $3",["0"]]],0,0,0,0,0,0,0,"00"],FK:["500","00","[2-7]\\d{4}",[5]],FM:["691","00","(?:[39]\\d\\d|820)\\d{4}",[7],[["(\\d{3})(\\d{4})","$1 $2",["[389]"]]]],FO:["298","00","[2-9]\\d{5}",[6],[["(\\d{2})(\\d{2})(\\d{2})","$1 $2 $3",["[2-9]"]]],0,0,"(10(?:01|[12]0|88))"],FR:["33","00","[1-9]\\d{8}",[9],[["(\\d{3})(\\d{2})(\\d{2})(\\d{2})","$1 $2 $3 $4",["8"],"0 $1"],["(\\d)(\\d{2})(\\d{2})(\\d{2})(\\d{2})","$1 $2 $3 $4 $5",["[1-79]"],"0$1"]],"0"],GA:["241","00","(?:[067]\\d|11)\\d{6}|[2-7]\\d{6}",[7,8],[["(\\d)(\\d{2})(\\d{2})(\\d{2})","$1 $2 $3 $4",["[2-7]"],"0$1"],["(\\d{2})(\\d{2})(\\d{2})(\\d{2})","$1 $2 $3 $4",["0"]],["(\\d{2})(\\d{2})(\\d{2})(\\d{2})","$1 $2 $3 $4",["11|[67]"],"0$1"]],0,0,"0(11\\d{6}|60\\d{6}|61\\d{6}|6[256]\\d{6}|7[467]\\d{6})","$1"],GB:["44","00","[1-357-9]\\d{9}|[18]\\d{8}|8\\d{6}",[7,9,10],[["(\\d{3})(\\d{4})","$1 $2",["800","8001","80011","800111","8001111"],"0$1"],["(\\d{3})(\\d{2})(\\d{2})","$1 $2 $3",["845","8454","84546","845464"],"0$1"],["(\\d{3})(\\d{6})","$1 $2",["800"],"0$1"],["(\\d{5})(\\d{4,5})","$1 $2",["1(?:38|5[23]|69|76|94)","1(?:(?:38|69)7|5(?:24|39)|768|946)","1(?:3873|5(?:242|39[4-6])|(?:697|768)[347]|9467)"],"0$1"],["(\\d{4})(\\d{5,6})","$1 $2",["1(?:[2-69][02-9]|[78])"],"0$1"],["(\\d{2})(\\d{4})(\\d{4})","$1 $2 $3",["[25]|7(?:0|6[02-9])","[25]|7(?:0|6(?:[03-9]|2[356]))"],"0$1"],["(\\d{4})(\\d{6})","$1 $2",["7"],"0$1"],["(\\d{3})(\\d{3})(\\d{4})","$1 $2 $3",["[1389]"],"0$1"]],"0",0,"0|180020",0,0,0,[["(?:1(?:1(?:3(?:[0-58]\\d\\d|73[0-5])|4(?:(?:[0-5]\\d|70)\\d|69[7-9])|(?:(?:5[0-26-9]|[78][0-49])\\d|6(?:[0-4]\\d|5[01]))\\d)|(?:2(?:(?:0[024-9]|2[3-9]|3[3-79]|4[1-689]|[58][02-9]|6[0-47-9]|7[013-9]|9\\d)\\d|1(?:[0-7]\\d|8[0-3]))|(?:3(?:0\\d|1[0-8]|[25][02-9]|3[02-579]|[468][0-46-9]|7[1-35-79]|9[2-578])|4(?:0[03-9]|[137]\\d|[28][02-57-9]|4[02-69]|5[0-8]|[69][0-79])|5(?:0[1-35-9]|[16]\\d|2[024-9]|3[015689]|4[02-9]|5[03-9]|7[0-35-9]|8[0-468]|9[0-57-9])|6(?:0[034689]|1\\d|2[0-35689]|[38][013-9]|4[1-467]|5[0-69]|6[13-9]|7[0-8]|9[0-24578])|7(?:0[0246-9]|2\\d|3[0236-8]|4[03-9]|5[0-46-9]|6[013-9]|7[0-35-9]|8[024-9]|9[02-9])|8(?:0[35-9]|2[1-57-9]|3[02-578]|4[0-578]|5[124-9]|6[2-69]|7\\d|8[02-9]|9[02569])|9(?:0[02-589]|[18]\\d|2[02-689]|3[1-57-9]|4[2-9]|5[0-579]|6[2-47-9]|7[0-24578]|9[2-57]))\\d)\\d)|2(?:0[013478]|3[0189]|4[017]|8[0-46-9]|9[0-2])\\d{3})\\d{4}|1(?:2(?:0(?:46[1-4]|87[2-9])|545[1-79]|76(?:2\\d|3[1-8]|6[1-6])|9(?:7(?:2[0-4]|3[2-5])|8(?:2[2-8]|7[0-47-9]|8[3-5])))|3(?:6(?:38[2-5]|47[23])|8(?:47[04-9]|64[0157-9]))|4(?:044[1-7]|20(?:2[23]|8\\d)|6(?:0(?:30|5[2-57]|6[1-8]|7[2-8])|140)|8(?:052|87[1-3]))|5(?:2(?:4(?:3[2-79]|6\\d)|76\\d)|6(?:26[06-9]|686))|6(?:06(?:4\\d|7[4-79])|295[5-7]|35[34]\\d|47(?:24|61)|59(?:5[08]|6[67]|74)|9(?:55[0-4]|77[23]))|7(?:26(?:6[13-9]|7[0-7])|(?:442|688)\\d|50(?:2[0-3]|[3-68]2|76))|8(?:27[56]\\d|37(?:5[2-5]|8[239])|843[2-58])|9(?:0(?:0(?:6[1-8]|85)|52\\d)|3583|4(?:66[1-8]|9(?:2[01]|81))|63(?:23|3[1-4])|9561))\\d{3}",[9,10]],["7(?:457[0-57-9]|700[01]|911[028])\\d{5}|7(?:[1-3]\\d\\d|4(?:[0-46-9]\\d|5[0-689])|5(?:0[0-8]|[13-9]\\d|2[0-35-9])|7(?:0[1-9]|[1-7]\\d|8[02-9]|9[0-689])|8(?:[014-9]\\d|[23][0-8])|9(?:[024-9]\\d|1[02-9]|3[0-689]))\\d{6}",[10]],["80[08]\\d{7}|800\\d{6}|8001111"],["(?:8(?:4[2-5]|7[0-3])|9(?:[01]\\d|8[2-49]))\\d{7}|845464\\d",[7,10]],["70\\d{8}",[10]],0,["(?:3[0347]|55)\\d{8}",[10]],["76(?:464|652)\\d{5}|76(?:0[0-28]|2[356]|34|4[01347]|5[49]|6[0-369]|77|8[14]|9[139])\\d{6}",[10]],["56\\d{8}",[10]]],0," x"],GD:["1","011","(?:473|[58]\\d\\d|900)\\d{7}",[10],0,"1",0,"([2-9]\\d{6})$|1","473$1",0,"473"],GE:["995","00","(?:[3-57]\\d\\d|800)\\d{6}",[9],[["(\\d{3})(\\d{3})(\\d{3})","$1 $2 $3",["70"],"0$1"],["(\\d{2})(\\d{3})(\\d{2})(\\d{2})","$1 $2 $3 $4",["32"],"0$1"],["(\\d{3})(\\d{2})(\\d{2})(\\d{2})","$1 $2 $3 $4",["[57]"]],["(\\d{3})(\\d{2})(\\d{2})(\\d{2})","$1 $2 $3 $4",["[348]"],"0$1"]],"0"],GF:["594","00","(?:694\\d|7093)\\d{5}|(?:59|[89]\\d)\\d{7}",[9],[["(\\d{3})(\\d{2})(\\d{2})(\\d{2})","$1 $2 $3 $4",["[5-7]|80[6-9]|9[47]"],"0$1"],["(\\d{3})(\\d{2})(\\d{2})(\\d{2})","$1 $2 $3 $4",["[89]"],"0$1"]],"0"],GG:["44","00","(?:1481|[357-9]\\d{3})\\d{6}|8\\d{6}(?:\\d{2})?",[7,9,10],0,"0",0,"([25-9]\\d{5})$|0|180020","1481$1",0,0,[["1481[25-9]\\d{5}",[10]],["7(?:(?:781|839)\\d|911[17])\\d{5}",[10]],["80[08]\\d{7}|800\\d{6}|8001111"],["(?:8(?:4[2-5]|7[0-3])|9(?:[01]\\d|8[0-3]))\\d{7}|845464\\d",[7,10]],["70\\d{8}",[10]],0,["(?:3[0347]|55)\\d{8}",[10]],["76(?:464|652)\\d{5}|76(?:0[0-28]|2[356]|34|4[01347]|5[49]|6[0-369]|77|8[14]|9[139])\\d{6}",[10]],["56\\d{8}",[10]]]],GH:["233","00","[235]\\d{8}|800\\d{5,6}",[8,9],[["(\\d{3})(\\d{5})","$1 $2",["8"],"0$1"],["(\\d{2})(\\d{3})(\\d{4})","$1 $2 $3",["[2358]"],"0$1"]],"0"],GI:["350","00","(?:[25]\\d|60)\\d{6}",[8],[["(\\d{3})(\\d{5})","$1 $2",["2"]]]],GL:["299","00","(?:19|[2-689]\\d|70)\\d{4}",[6],[["(\\d{2})(\\d{2})(\\d{2})","$1 $2 $3",["19|[2-9]"]]]],GM:["220","00","[48]\\d{8}|[2-9]\\d{6}",[7,9],[["(\\d{3})(\\d{4})","$1 $2",["[235-9]|4(?:[0-35]|4[16-9])"]],["(\\d{2})(\\d{3})(\\d{4})","$1 $2 $3",["[48]"]]]],GN:["224","00","722\\d{6}|(?:3|6\\d)\\d{7}",[8,9],[["(\\d{2})(\\d{2})(\\d{2})(\\d{2})","$1 $2 $3 $4",["3"]],["(\\d{3})(\\d{2})(\\d{2})(\\d{2})","$1 $2 $3 $4",["[67]"]]]],GP:["590","00","7090\\d{5}|(?:[56]9|[89]\\d)\\d{7}",[9],[["(\\d{3})(\\d{2})(\\d{2})(\\d{2})","$1 $2 $3 $4",["[5-79]|80[6-9]"],"0$1"],["(\\d{3})(\\d{2})(\\d{2})(\\d{2})","$1 $2 $3 $4",["8"],"0$1"]],"0",0,0,0,0,0,[["(?:59(?:0(?:[0-589]\\d|6[0-689]|7[07-9])|87\\d)|80[6-9]\\d\\d)\\d{4}"],["(?:69(?:0\\d\\d|1(?:2[2-9]|3[0-5]))|7090[0-4])\\d{4}"],["80[0-5]\\d{6}"],["8[129]\\d{7}"],0,0,0,0,["9(?:(?:39[5-7]|76[018])\\d|475[0-6])\\d{4}"]]],GQ:["240","00","222\\d{6}|(?:3\\d|55|[89]0)\\d{7}",[9],[["(\\d{3})(\\d{3})(\\d{3})","$1 $2 $3",["[235]"]],["(\\d{3})(\\d{6})","$1 $2",["[89]"]]]],GR:["30","00","5005000\\d{3}|8\\d{9,11}|(?:[269]\\d|70)\\d{8}",[10,11,12],[["(\\d{2})(\\d{4})(\\d{4})","$1 $2 $3",["21|7"]],["(\\d{4})(\\d{6})","$1 $2",["2(?:2|3[2-57-9]|4[2-469]|5[2-59]|6[2-9]|7[2-69]|8[2-49])|5"]],["(\\d{3})(\\d{3})(\\d{4})","$1 $2 $3",["[2689]"]],["(\\d{3})(\\d{3,4})(\\d{5})","$1 $2 $3",["8"]]]],GT:["502","00","80\\d{6}|(?:1\\d{3}|[2-7])\\d{7}",[8,11],[["(\\d{4})(\\d{4})","$1 $2",["[2-8]"]],["(\\d{4})(\\d{3})(\\d{4})","$1 $2 $3",["1"]]]],GU:["1","011","(?:[58]\\d\\d|671|900)\\d{7}",[10],0,"1",0,"([2-9]\\d{6})$|1","671$1",0,"671"],GW:["245","00","[49]\\d{8}|4\\d{6}",[7,9],[["(\\d{3})(\\d{4})","$1 $2",["40"]],["(\\d{3})(\\d{3})(\\d{3})","$1 $2 $3",["[49]"]]]],GY:["592","001","(?:[2-8]\\d{3}|9008)\\d{3}",[7],[["(\\d{3})(\\d{4})","$1 $2",["[2-9]"]]]],HK:["852","00(?:30|5[09]|[126-9]?)","8[0-46-9]\\d{6,7}|9\\d{4,7}|(?:[2-7]|9\\d{3})\\d{7}",[5,6,7,8,9,11],[["(\\d{3})(\\d{2,5})","$1 $2",["900","9003"]],["(\\d{4})(\\d{4})","$1 $2",["[2-7]|8[1-4]|9(?:0[1-9]|[1-8])"]],["(\\d{3})(\\d{3})(\\d{3})","$1 $2 $3",["8"]],["(\\d{3})(\\d{2})(\\d{3})(\\d{3})","$1 $2 $3 $4",["9"]]],0,0,0,0,0,0,0,"00"],HN:["504","00","8\\d{10}|[237-9]\\d{7}",[8,11],[["(\\d{4})(\\d{4})","$1-$2",["[237-9]"]]]],HR:["385","00","[2-69]\\d{8}|80\\d{5,7}|[1-79]\\d{7}|6\\d{6}",[7,8,9],[["(\\d{2})(\\d{2})(\\d{3})","$1 $2 $3",["6[01]"],"0$1"],["(\\d{3})(\\d{2})(\\d{2,3})","$1 $2 $3",["8"],"0$1"],["(\\d)(\\d{4})(\\d{3})","$1 $2 $3",["1"],"0$1"],["(\\d{2})(\\d{3})(\\d{3,4})","$1 $2 $3",["6|7[245]"],"0$1"],["(\\d{2})(\\d{3})(\\d{3,4})","$1 $2 $3",["9"],"0$1"],["(\\d{2})(\\d{3})(\\d{3,4})","$1 $2 $3",["[2-57]"],"0$1"],["(\\d{3})(\\d{3})(\\d{3})","$1 $2 $3",["8"],"0$1"]],"0"],HT:["509","00","[2-589]\\d{7}",[8],[["(\\d{2})(\\d{2})(\\d{4})","$1 $2 $3",["[2-589]"]]]],HU:["36","00","[235-7]\\d{8}|[1-9]\\d{7}",[8,9],[["(\\d)(\\d{3})(\\d{4})","$1 $2 $3",["1"],"(06 $1)"],["(\\d{2})(\\d{3})(\\d{3})","$1 $2 $3",["[27][2-9]|3[2-7]|4[24-9]|5[2-79]|6|8[2-57-9]|9[2-69]"],"(06 $1)"],["(\\d{2})(\\d{3})(\\d{3,4})","$1 $2 $3",["[2-9]"],"06 $1"]],"06"],ID:["62","00[89]","00[1-9]\\d{9,14}|(?:[1-36]|8\\d{5})\\d{6}|00\\d{9}|[1-9]\\d{8,10}|[2-9]\\d{7}",[7,8,9,10,11,12,13,14,15,16,17],[["(\\d)(\\d{3})(\\d{3})","$1 $2 $3",["15"]],["(\\d{2})(\\d{5,9})","$1 $2",["2[124]|[36]1"],"(0$1)"],["(\\d{3})(\\d{5,7})","$1 $2",["800"],"0$1"],["(\\d{3})(\\d{5,8})","$1 $2",["[2-79]"],"(0$1)"],["(\\d{3})(\\d{3,4})(\\d{3})","$1-$2-$3",["8[1-35-9]"],"0$1"],["(\\d{3})(\\d{6,8})","$1 $2",["1"],"0$1"],["(\\d{3})(\\d{3})(\\d{4})","$1 $2 $3",["804"],"0$1"],["(\\d{3})(\\d)(\\d{3})(\\d{3})","$1 $2 $3 $4",["80"],"0$1"],["(\\d{3})(\\d{4})(\\d{4,5})","$1-$2-$3",["8"],"0$1"]],"0"],IE:["353","00","(?:1\\d|[2569])\\d{6,8}|4\\d{6,9}|7\\d{8}|8\\d{8,9}",[7,8,9,10],[["(\\d{2})(\\d{5})","$1 $2",["2[24-9]|47|58|6[237-9]|9[35-9]"],"(0$1)"],["(\\d{3})(\\d{5})","$1 $2",["[45]0"],"(0$1)"],["(\\d)(\\d{3,4})(\\d{4})","$1 $2 $3",["1"],"(0$1)"],["(\\d{2})(\\d{3})(\\d{3,4})","$1 $2 $3",["[2569]|4[1-69]|7[14]"],"(0$1)"],["(\\d{3})(\\d{3})(\\d{3})","$1 $2 $3",["70|81"],"0$1"],["(\\d{2})(\\d{3})(\\d{4})","$1 $2 $3",["[78]"],"0$1"],["(\\d{4})(\\d{3})(\\d{3})","$1 $2 $3",["1"]],["(\\d{2})(\\d{4})(\\d{4})","$1 $2 $3",["4"],"(0$1)"],["(\\d{2})(\\d)(\\d{3})(\\d{4})","$1 $2 $3 $4",["8"],"0$1"]],"0"],IL:["972","0(?:0|1(?:05|[2-9]))","1\\d{6}(?:\\d{3,5})?|[57]\\d{8}|[1-489]\\d{7}",[7,8,9,10,11,12],[["(\\d{4})(\\d{3})","$1-$2",["125"]],["(\\d{4})(\\d{2})(\\d{2})","$1-$2-$3",["121"]],["(\\d)(\\d{3})(\\d{4})","$1-$2-$3",["[2-489]"],"0$1"],["(\\d{2})(\\d{3})(\\d{4})","$1-$2-$3",["[57]"],"0$1"],["(\\d{4})(\\d{3})(\\d{3})","$1-$2-$3",["12"]],["(\\d{4})(\\d{6})","$1-$2",["159"]],["(\\d)(\\d{3})(\\d{3})(\\d{3})","$1-$2-$3-$4",["1[7-9]"]],["(\\d{3})(\\d{1,2})(\\d{3})(\\d{4})","$1-$2 $3-$4",["15"]]],"0"],IM:["44","00","1624\\d{6}|(?:[3578]\\d|90)\\d{8}",[10],0,"0",0,"([25-8]\\d{5})$|0|180020","1624$1",0,0,[["1624(?:230|[5-8]\\d\\d)\\d{3}"],["76245[06]\\d{4}|7(?:4576|[59]24\\d|62(?:0\\d|4[0-4689]))\\d{5}"],["808162\\d{4}"],["8(?:440[49]06|72299\\d)\\d{3}|(?:8(?:45|70)|90[0167])624\\d{4}"],["70\\d{8}"],0,["3440[49]06\\d{3}|(?:3(?:08162|3\\d{4}|45624|7(?:0624|2299))|55\\d{4})\\d{4}"],0,["56\\d{8}"]]],IN:["91","00","(?:000800|[2-9]\\d\\d)\\d{7}|1\\d{7,12}",[8,9,10,11,12,13],[["(\\d{8})","$1",["5(?:0|2[23]|3[03]|[67]1|88)","5(?:0|2(?:21|3)|3(?:0|3[23])|616|717|888)","5(?:0|2(?:21|3)|3(?:0|3[23])|616|717|8888)"],0,1],["(\\d{4})(\\d{4,5})","$1 $2",["180","1800"],0,1],["(\\d{3})(\\d{3})(\\d{4})","$1 $2 $3",["140"],0,1],["(\\d{2})(\\d{4})(\\d{4})","$1 $2 $3",["11|2[02]|33|4[04]|79[1-5]|80[2-46]","11|2[02]|33|4[04]|79[1-5]|80(?:[2-4]|6[0-589])","11|2[02]|33|4[04]|79(?:[1245]|3(?:[02-9]|1[0-24-9]))|80(?:[2-4]|6[0-589])"],"0$1",1],["(\\d{3})(\\d{3})(\\d{4})","$1 $2 $3",["1(?:2[0-249]|3[0-25]|4[145]|[68]|7[1257])|2(?:1[257]|3[013]|4[01]|5[0137]|6[0158]|78|8[1568])|3(?:26|4[1-3]|5[34]|6[01489]|7[02-46]|8[159])|4(?:1[36]|2[1-47]|5[12]|6[0-26-9]|7[0-24-9]|8[013-57]|9[014-7])|5(?:1[025]|22|[36][25]|4[28]|5[12]|[78]1)|6(?:12|[2-4]1|5[17]|6[13]|80)|7(?:12|3[134]|61|88)|8(?:16|2[014]|3[126]|6[136]|7[078]|8[34]|91)|(?:43|59|75)[15]|(?:1[59]|29|67)[14]","1(?:2[0-24]|3[0-25]|4[145]|[59][14]|6[1-9]|7[1257]|8[1-57-9])|2(?:1[257]|3[013]|4[01]|5[0137]|6[058]|78|8[1568]|9[14])|3(?:26|4[1-3]|5[34]|6[01489]|7[02-46]|8[159])|4(?:1[36]|2[1-47]|3[15]|5[12]|6[0-26-9]|7[0-24-9]|8[013-57]|9[014-7])|5(?:1[025]|22|[36][25]|4[28]|[578]1|9[15])|674|7(?:(?:3[34]|5[15])[2-6]|61[346]|88[0-8])|8(?:70[2-6]|84[235-7]|91[3-7])|(?:1(?:29|60|8[06])|261|552|6(?:12|[2-47]1|5[17]|6[13]|80)|7(?:12|31)|8(?:16|2[014]|3[126]|6[136]|7[78]|83))[2-7]","1(?:2[0-24]|3[0-25]|4[145]|[59][14]|6[1-9]|7[1257]|8[1-57-9])|2(?:1[257]|3[013]|4[01]|5[0137]|6[058]|78|8[1568]|9[14])|3(?:26|4[1-3]|5[34]|6[01489]|7[02-46]|8[159])|4(?:1[36]|2[1-47]|3[15]|5[12]|6[0-26-9]|7[0-24-9]|8[013-57]|9[014-7])|5(?:1[025]|22|[36][25]|4[28]|[578]1|9[15])|6(?:12(?:[2-6]|7[0-8])|74[2-7])|7(?:3171|5[15][2-6]|61[346]|88(?:[2-7]|82))|8(?:70[2-6]|84(?:[2356]|7[19])|91(?:[3-6]|7[19]))|73[134][2-6]|8(?:16|2[014]|3[126]|6[136]|7[78]|83)(?:[2-6]|7[19])|(?:1(?:29|60|8[06])|261|552|6(?:[2-4]1|5[17]|6[13]|7(?:1|4[0189])|80)|7(?:12|88[01]))[2-7]"],"0$1",1],["(\\d{4})(\\d{3})(\\d{3})","$1 $2 $3",["1(?:[2-479]|5[0235-9])|[2-5]|6(?:1[1358]|2[2457-9]|3[2-5]|4[235-7]|5[2-689]|6[24578]|7[235689]|8[1-6])|7(?:1[013-9]|3[129]|5[29]|6[02-5]|70)|807","1(?:[2-479]|5[0235-9])|[2-5]|6(?:1[1358]|2(?:[2457]|84|95)|3(?:[2-4]|55)|4[235-7]|5[2-689]|6[24578]|7(?:[23569]|8[0-57-9])|8[1-6])|7(?:1(?:[013-8]|9[6-9])|3(?:17|2[0-49]|9[2-57])|5(?:2[1-3]|9[0-6])|6(?:0[5689]|2[5-9]|3[02-8]|4|5[0-367])|70[13-7])|807[19]","1(?:[2-479]|5(?:[0236-9]|5[013-9]))|[2-5]|6(?:2(?:84|95)|355|8(?:28[235-7]|3))|73179|807(?:1|9[1-3])|(?:1552|6(?:(?:1[1358]|2[2457]|3[2-4]|4[235-7]|5[2-689]|6[24578])\\d|7(?:[23569]\\d|8[0-57-9])|8(?:[14-6]\\d|2[0-79]))|7(?:1(?:[013-8]\\d|9[6-9])|3(?:2[0-49]|9[2-57])|5(?:2[1-3]|9[0-6])|6(?:0[5689]|2[5-9]|3[02-8]|4\\d|5[0-367])|70[13-7]))[2-7]"],"0$1",1],["(\\d{5})(\\d{5})","$1 $2",["16|[6-9]"],"0$1",1],["(\\d{4})(\\d{2,4})(\\d{4})","$1 $2 $3",["18[06]","18[06]0"],0,1],["(\\d{4})(\\d{3})(\\d{3})(\\d{3})","$1 $2 $3 $4",["18"],0,1]],"0"],IO:["246","00","3\\d{6}",[7],[["(\\d{3})(\\d{4})","$1 $2",["3"]]]],IQ:["964","00","(?:1|7\\d\\d)\\d{7}|[2-6]\\d{7,8}",[8,9,10],[["(\\d)(\\d{3})(\\d{4})","$1 $2 $3",["1"],"0$1"],["(\\d{2})(\\d{3})(\\d{3,4})","$1 $2 $3",["[2-6]"],"0$1"],["(\\d{3})(\\d{3})(\\d{4})","$1 $2 $3",["7"],"0$1"]],"0"],IR:["98","00","(?:[1-8]\\d\\d|9)\\d{3,4}|(?:[1-8]\\d|9[0-79])\\d{8}",[4,5,6,7,10],[["(\\d{4,5})","$1",["96"],"0$1"],["(\\d{2})(\\d{4,5})","$1 $2",["(?:1[137]|2[13-68]|3[1458]|4[145]|5[1468]|6[16]|7[1467]|8[13467])[12689]"],"0$1"],["(\\d{3})(\\d{3})(\\d{3,4})","$1 $2 $3",["9"],"0$1"],["(\\d{2})(\\d{4})(\\d{4})","$1 $2 $3",["[1-8]"],"0$1"]],"0"],IS:["354","00|1(?:0(?:01|[12]0)|100)","(?:38\\d|[4-9])\\d{6}",[7,9],[["(\\d{3})(\\d{4})","$1 $2",["[4-9]"]],["(\\d{3})(\\d{3})(\\d{3})","$1 $2 $3",["3"]]],0,0,0,0,0,0,0,"00"],IT:["39","00","0\\d{5,11}|1\\d{8,10}|3(?:[0-8]\\d{7,10}|9\\d{7,8})|(?:43|55|70)\\d{8}|8\\d{5}(?:\\d{2,4})?",[6,7,8,9,10,11,12],[["(\\d{2})(\\d{4,6})","$1 $2",["0[26]"]],["(\\d{3})(\\d{3,6})","$1 $2",["0[13-57-9][0159]|8(?:03|4[17]|9[2-5])","0[13-57-9][0159]|8(?:03|4[17]|9(?:2|3[04]|[45][0-4]))"]],["(\\d{4})(\\d{2,6})","$1 $2",["0(?:[13-579][2-46-8]|8[236-8])"]],["(\\d{4})(\\d{4})","$1 $2",["894"]],["(\\d{2})(\\d{3,4})(\\d{4})","$1 $2 $3",["0[26]|5"]],["(\\d{3})(\\d{3})(\\d{3,4})","$1 $2 $3",["1(?:44|[679])|[378]|43"]],["(\\d{3})(\\d{3,4})(\\d{4})","$1 $2 $3",["0[13-57-9][0159]|14"]],["(\\d{2})(\\d{4})(\\d{5})","$1 $2 $3",["0[26]"]],["(\\d{4})(\\d{3})(\\d{4})","$1 $2 $3",["0"]],["(\\d{3})(\\d{4})(\\d{4,5})","$1 $2 $3",["[03]"]]],0,0,0,0,0,0,[["0(?:669[0-79]\\d{1,6}|831\\d{2,8})|0(?:1(?:[0159]\\d|[27][1-5]|31|4[1-4]|6[1356]|8[2-57])|2\\d\\d|3(?:[0159]\\d|2[1-4]|3[12]|[48][1-6]|6[2-59]|7[1-7])|4(?:[0159]\\d|[23][1-9]|4[245]|6[1-5]|7[1-4]|81)|5(?:[0159]\\d|2[1-5]|3[2-6]|4[1-79]|6[4-6]|7[1-578]|8[3-8])|6(?:[0-57-9]\\d|6[0-8])|7(?:[0159]\\d|2[12]|3[1-7]|4[2-46]|6[13569]|7[13-6]|8[1-59])|8(?:[0159]\\d|2[3-578]|3[2356]|[6-8][1-5])|9(?:[0159]\\d|[238][1-5]|4[12]|6[1-8]|7[1-6]))\\d{2,7}"],["3[2-9]\\d{7,8}|(?:31|43)\\d{8}",[9,10]],["80(?:0\\d{3}|3)\\d{3}",[6,9]],["(?:0878\\d{3}|89(?:2\\d|3[04]|4(?:[0-4]|[5-9]\\d\\d)|5[0-4]))\\d\\d|(?:1(?:44|6[346])|89(?:38|5[5-9]|9))\\d{6}",[6,8,9,10]],["1(?:78\\d|99)\\d{6}",[9,10]],["3[2-8]\\d{9,10}",[11,12]],0,0,["55\\d{8}",[10]],["84(?:[08]\\d{3}|[17])\\d{3}",[6,9]]]],JE:["44","00","1534\\d{6}|(?:[3578]\\d|90)\\d{8}",[10],0,"0",0,"([0-24-8]\\d{5})$|0|180020","1534$1",0,0,[["1534[0-24-8]\\d{5}"],["7(?:(?:(?:50|82)9|937)\\d|7(?:00[378]|97\\d))\\d{5}"],["80(?:07(?:35|81)|8901)\\d{4}"],["(?:8(?:4(?:4(?:4(?:05|42|69)|703)|5(?:041|800))|7(?:0002|1206))|90(?:066[59]|1810|71(?:07|55)))\\d{4}"],["701511\\d{4}"],0,["(?:3(?:0(?:07(?:35|81)|8901)|3\\d{4}|4(?:4(?:4(?:05|42|69)|703)|5(?:041|800))|7(?:0002|1206))|55\\d{4})\\d{4}"],["76(?:464|652)\\d{5}|76(?:0[0-28]|2[356]|34|4[01347]|5[49]|6[0-369]|77|8[14]|9[139])\\d{6}"],["56\\d{8}"]]],JM:["1","011","(?:[58]\\d\\d|658|900)\\d{7}",[10],0,"1",0,0,0,0,"658|876"],JO:["962","00","(?:(?:[2689]|7\\d)\\d|32|427|53)\\d{6}",[8,9],[["(\\d)(\\d{3})(\\d{4})","$1 $2 $3",["[2356]|87"],"(0$1)"],["(\\d{3})(\\d{5,6})","$1 $2",["[89]"],"0$1"],["(\\d{2})(\\d{7})","$1 $2",["70"],"0$1"],["(\\d)(\\d{4})(\\d{4})","$1 $2 $3",["[47]"],"0$1"]],"0"],JP:["81","010","00[1-9]\\d{6,14}|[25-9]\\d{9}|(?:00|[1-9]\\d\\d)\\d{6}",[8,9,10,11,12,13,14,15,16,17],[["(\\d{3})(\\d{3})(\\d{3})","$1-$2-$3",["(?:12|57|99)0"],"0$1"],["(\\d{4})(\\d)(\\d{4})","$1-$2-$3",["1(?:26|3[79]|4[56]|5[4-68]|6[3-5])|499|5(?:76|97)|746|8(?:3[89]|47|51)|9(?:80|9[16])","1(?:267|3(?:7[247]|9[278])|466|5(?:47|58|64)|6(?:3[245]|48|5[4-68]))|499[2468]|5(?:76|97)9|7468|8(?:3(?:8[7-9]|96)|477|51[2-9])|9(?:802|9(?:1[23]|69))|1(?:45|58)[67]","1(?:267|3(?:7[247]|9[278])|466|5(?:47|58|64)|6(?:3[245]|48|5[4-68]))|499[2468]|5(?:769|979[2-69])|7468|8(?:3(?:8[7-9]|96[2457-9])|477|51[2-9])|9(?:802|9(?:1[23]|69))|1(?:45|58)[67]"],"0$1"],["(\\d{2})(\\d{3})(\\d{4})","$1-$2-$3",["60"],"0$1"],["(\\d)(\\d{4})(\\d{4})","$1-$2-$3",["3|4(?:2[09]|7[01])|6[1-9]","3|4(?:2(?:0|9[02-69])|7(?:0[019]|1))|6[1-9]"],"0$1"],["(\\d{2})(\\d{3})(\\d{4})","$1-$2-$3",["1(?:1|5[45]|77|88|9[69])|2(?:2[1-37]|3[0-269]|4[59]|5|6[24]|7[1-358]|8[1369]|9[0-38])|4(?:[28][1-9]|3[0-57]|[45]|6[248]|7[2-579]|9[29])|5(?:2|3[0459]|4[0-369]|5[29]|8[02389]|9[0-389])|7(?:2[02-46-9]|34|[58]|6[0249]|7[57]|9[2-6])|8(?:2[124589]|3[26-9]|49|51|6|7[0-468]|8[68]|9[019])|9(?:[23][1-9]|4[15]|5[138]|6[1-3]|7[156]|8[189]|9[1-489])","1(?:1|5(?:4[018]|5[017])|77|88|9[69])|2(?:2(?:[127]|3[014-9])|3[0-269]|4[59]|5(?:[1-3]|5[0-69]|9[19])|62|7(?:[1-35]|8[0189])|8(?:[16]|3[0134]|9[0-5])|9(?:[028]|17))|4(?:2(?:[13-79]|8[014-6])|3[0-57]|[45]|6[248]|7[2-47]|8[1-9]|9[29])|5(?:2|3(?:[045]|9[0-8])|4[0-369]|5[29]|8[02389]|9[0-3])|7(?:2[02-46-9]|34|[58]|6[0249]|7[57]|9(?:[23]|4[0-59]|5[01569]|6[0167]))|8(?:2(?:[1258]|4[0-39]|9[0-2469])|3(?:[29]|60)|49|51|6(?:[0-24]|36|5[0-3589]|7[23]|9[01459])|7[0-468]|8[68])|9(?:[23][1-9]|4[15]|5[138]|6[1-3]|7[156]|8[189]|9(?:[1289]|3[34]|4[0178]))|(?:264|837)[016-9]|2(?:57|93)[015-9]|(?:25[0468]|422|838)[01]|(?:47[59]|59[89]|8(?:6[68]|9))[019]","1(?:1|5(?:4[018]|5[017])|77|88|9[69])|2(?:2[127]|3[0-269]|4[59]|5(?:[1-3]|5[0-69]|9(?:17|99))|6(?:2|4[016-9])|7(?:[1-35]|8[0189])|8(?:[16]|3[0134]|9[0-5])|9(?:[028]|17))|4(?:2(?:[13-79]|8[014-6])|3[0-57]|[45]|6[248]|7[2-47]|9[29])|5(?:2|3(?:[045]|9(?:[0-58]|6[4-9]|7[0-35689]))|4[0-369]|5[29]|8[02389]|9[0-3])|7(?:2[02-46-9]|34|[58]|6[0249]|7[57]|9(?:[23]|4[0-59]|5[01569]|6[0167]))|8(?:2(?:[1258]|4[0-39]|9[0169])|3(?:[29]|60|7(?:[017-9]|6[6-8]))|49|51|6(?:[0-24]|36[2-57-9]|5(?:[0-389]|5[23])|6(?:[01]|9[178])|7(?:2[2-468]|3[78])|9[0145])|7[0-468]|8[68])|9(?:4[15]|5[138]|7[156]|8[189]|9(?:[1289]|3(?:31|4[357])|4[0178]))|(?:8294|96)[1-3]|2(?:57|93)[015-9]|(?:223|8699)[014-9]|(?:25[0468]|422|838)[01]|(?:48|8292|9[23])[1-9]|(?:47[59]|59[89]|8(?:68|9))[019]"],"0$1"],["(\\d{3})(\\d{2})(\\d{4})","$1-$2-$3",["[14]|[289][2-9]|5[3-9]|7[2-4679]"],"0$1"],["(\\d{3})(\\d{3})(\\d{4})","$1-$2-$3",["800"],"0$1"],["(\\d{2})(\\d{4})(\\d{4})","$1-$2-$3",["[25-9]"],"0$1"]],"0",0,"(000[2569]\\d{4,6})$|(?:(?:003768)0?)|0","$1"],KE:["254","000","(?:[17]\\d\\d|900)\\d{6}|(?:2|80)0\\d{6,7}|[4-6]\\d{6,8}",[7,8,9,10],[["(\\d{2})(\\d{5,7})","$1 $2",["[24-6]"],"0$1"],["(\\d{3})(\\d{6})","$1 $2",["[17]"],"0$1"],["(\\d{3})(\\d{3})(\\d{3,4})","$1 $2 $3",["[89]"],"0$1"]],"0"],KG:["996","00","8\\d{9}|[235-9]\\d{8}",[9,10],[["(\\d{4})(\\d{5})","$1 $2",["3(?:1[346]|[24-79])"],"0$1"],["(\\d{3})(\\d{3})(\\d{3})","$1 $2 $3",["[235-79]|88"],"0$1"],["(\\d{3})(\\d{3})(\\d)(\\d{2,3})","$1 $2 $3 $4",["8"],"0$1"]],"0"],KH:["855","00[14-9]","1\\d{9}|[1-9]\\d{7,8}",[8,9,10],[["(\\d{2})(\\d{3})(\\d{3,4})","$1 $2 $3",["[1-9]"],"0$1"],["(\\d{4})(\\d{3})(\\d{3})","$1 $2 $3",["1"]]],"0"],KI:["686","00","(?:[37]\\d|6[0-79])\\d{6}|(?:[2-48]\\d|50)\\d{3}",[5,8],0,"0"],KM:["269","00","[3478]\\d{6}",[7],[["(\\d{3})(\\d{2})(\\d{2})","$1 $2 $3",["[3478]"]]]],KN:["1","011","(?:[58]\\d\\d|900)\\d{7}",[10],0,"1",0,"([2-7]\\d{6})$|1","869$1",0,"869"],KP:["850","00|99","85\\d{6}|(?:19\\d|[2-7])\\d{7}",[8,10],[["(\\d{2})(\\d{3})(\\d{3})","$1 $2 $3",["8"],"0$1"],["(\\d)(\\d{3})(\\d{4})","$1 $2 $3",["[2-7]"],"0$1"],["(\\d{3})(\\d{3})(\\d{4})","$1 $2 $3",["1"],"0$1"]],"0"],KR:["82","00(?:[125689]|3(?:[46]5|91)|7(?:00|27|3|55|6[126]))","00[1-9]\\d{8,11}|(?:[12]|5\\d{3})\\d{7}|[13-6]\\d{9}|(?:[1-6]\\d|80)\\d{7}|[3-6]\\d{4,5}|(?:00|7)0\\d{8}",[5,6,8,9,10,11,12,13,14],[["(\\d{2})(\\d{3,4})","$1-$2",["(?:3[1-3]|[46][1-4]|5[1-5])1"],"0$1"],["(\\d{4})(\\d{4})","$1-$2",["1"]],["(\\d)(\\d{3,4})(\\d{4})","$1-$2-$3",["2"],"0$1"],["(\\d{2})(\\d{3})(\\d{4})","$1-$2-$3",["[36]0|8"],"0$1"],["(\\d{2})(\\d{3,4})(\\d{4})","$1-$2-$3",["[1346]|5[1-5]"],"0$1"],["(\\d{2})(\\d{4})(\\d{4})","$1-$2-$3",["[57]"],"0$1"],["(\\d{2})(\\d{5})(\\d{4})","$1-$2-$3",["5"],"0$1"]],"0",0,"0(8(?:[1-46-8]|5\\d\\d))?"],KW:["965","00","18\\d{5}|(?:[2569]\\d|41)\\d{6}",[7,8],[["(\\d{4})(\\d{3,4})","$1 $2",["[169]|2(?:[235]|4[1-35-9])|52"]],["(\\d{3})(\\d{5})","$1 $2",["[245]"]]]],KY:["1","011","(?:345|[58]\\d\\d|900)\\d{7}",[10],0,"1",0,"([2-9]\\d{6})$|1","345$1",0,"345"],KZ:["7","810","8\\d{13}|[78]\\d{9}",[10,14],0,"8",0,0,0,0,"7",0,"8~10"],LA:["856","00","(?:2\\d|3)\\d{8}|(?:[235-8]\\d|41)\\d{6}",[8,9,10],[["(\\d{2})(\\d{3})(\\d{3})","$1 $2 $3",["2[13]|3[14]|[4-8]"],"0$1"],["(\\d{2})(\\d{2})(\\d{2})(\\d{3})","$1 $2 $3 $4",["3"],"0$1"],["(\\d{2})(\\d{2})(\\d{3})(\\d{3})","$1 $2 $3 $4",["2"],"0$1"]],"0"],LB:["961","00","[27-9]\\d{7}|[13-9]\\d{6}",[7,8],[["(\\d)(\\d{3})(\\d{3})","$1 $2 $3",["[13-69]|7(?:[2-57]|62|8[0-6]|9[04-9])|8[02-9]"],"0$1"],["(\\d{2})(\\d{3})(\\d{3})","$1 $2 $3",["[27-9]"]]],"0"],LC:["1","011","(?:[58]\\d\\d|758|900)\\d{7}",[10],0,"1",0,"([2-8]\\d{6})$|1","758$1",0,"758"],LI:["423","00","[68]\\d{8}|(?:[2378]\\d|90)\\d{5}",[7,9],[["(\\d{3})(\\d{2})(\\d{2})","$1 $2 $3",["[2379]|8(?:0[09]|7)","[2379]|8(?:0(?:02|9)|7)"]],["(\\d{3})(\\d{3})(\\d{3})","$1 $2 $3",["8"]],["(\\d{2})(\\d{3})(\\d{4})","$1 $2 $3",["69"]],["(\\d{3})(\\d{3})(\\d{3})","$1 $2 $3",["6"]]],"0",0,"(1001)|0"],LK:["94","00","[1-9]\\d{8}",[9],[["(\\d{2})(\\d{3})(\\d{4})","$1 $2 $3",["7"],"0$1"],["(\\d{3})(\\d{3})(\\d{3})","$1 $2 $3",["[1-689]"],"0$1"]],"0"],LR:["231","00","(?:[2457]\\d|33|88)\\d{7}|(?:2\\d|[4-6])\\d{6}",[7,8,9],[["(\\d)(\\d{3})(\\d{3})","$1 $2 $3",["4[67]|[56]"],"0$1"],["(\\d{2})(\\d{3})(\\d{3})","$1 $2 $3",["2"],"0$1"],["(\\d{2})(\\d{3})(\\d{4})","$1 $2 $3",["[2-578]"],"0$1"]],"0"],LS:["266","00","(?:[256]\\d\\d|800)\\d{5}",[8],[["(\\d{4})(\\d{4})","$1 $2",["[2568]"]]]],LT:["370","00","(?:[3469]\\d|52|[78]0)\\d{6}",[8],[["(\\d)(\\d{3})(\\d{4})","$1 $2 $3",["52[0-7]"],"(0-$1)",1],["(\\d{3})(\\d{2})(\\d{3})","$1 $2 $3",["[7-9]"],"0 $1",1],["(\\d{2})(\\d{6})","$1 $2",["37|4(?:[15]|6[1-8])"],"(0-$1)",1],["(\\d{3})(\\d{5})","$1 $2",["[3-6]"],"(0-$1)",1]],"0",0,"[08]"],LU:["352","00","35[013-9]\\d{4,8}|6\\d{8}|35\\d{2,4}|(?:[2457-9]\\d|3[0-46-9])\\d{2,9}",[4,5,6,7,8,9,10,11],[["(\\d{2})(\\d{3})","$1 $2",["2(?:0[2-689]|[2-9])|[3-57]|8(?:0[2-9]|[13-9])|9(?:0[89]|[2-579])"]],["(\\d{2})(\\d{2})(\\d{2})","$1 $2 $3",["2(?:0[2-689]|[2-9])|[3-57]|8(?:0[2-9]|[13-9])|9(?:0[89]|[2-579])"]],["(\\d{2})(\\d{2})(\\d{3})","$1 $2 $3",["20[2-689]"]],["(\\d{2})(\\d{2})(\\d{2})(\\d{1,2})","$1 $2 $3 $4",["20"]],["(\\d{2})(\\d{2})(\\d{2})(\\d{1,5})","$1 $2 $3 $4",["[3-57]|8[13-9]|9(?:0[89]|[2-579])|(?:2|80)[2-9]"]],["(\\d{3})(\\d{2})(\\d{3})","$1 $2 $3",["80[01]|90[015]"]],["(\\d{2})(\\d{2})(\\d{2})(\\d{3})","$1 $2 $3 $4",["20"]],["(\\d{3})(\\d{3})(\\d{3})","$1 $2 $3",["6"]],["(\\d{2})(\\d{2})(\\d{2})(\\d{2})(\\d{1,2})","$1 $2 $3 $4 $5",["20"]]],0,0,"(15(?:0[06]|1[12]|[35]5|4[04]|6[26]|77|88|99)\\d)"],LV:["371","00","(?:[268]\\d|78|90)\\d{6}",[8],[["(\\d{2})(\\d{3})(\\d{3})","$1 $2 $3",["[2679]|8[01]"]]]],LY:["218","00","[2-9]\\d{8}",[9],[["(\\d{2})(\\d{7})","$1-$2",["[2-9]"],"0$1"]],"0"],MA:["212","00","[5-8]\\d{8}",[9],[["(\\d{4})(\\d{5})","$1-$2",["892"],"0$1"],["(\\d{2})(\\d{7})","$1-$2",["8(?:0[0-7]|9)"],"0$1"],["(\\d)(\\d{2})(\\d{2})(\\d{2})(\\d{2})","$1 $2 $3 $4 $5",["[5-8]"],"0$1"]],"0",0,0,0,0,"[5-8]"],MC:["377","00","(?:[3489]|[67]\\d)\\d{7}",[8,9],[["(\\d{2})(\\d{3})(\\d{3})","$1 $2 $3",["4"],"0$1"],["(\\d{2})(\\d{2})(\\d{2})(\\d{2})","$1 $2 $3 $4",["[39]"]],["(\\d)(\\d{2})(\\d{2})(\\d{2})(\\d{2})","$1 $2 $3 $4 $5",["[67]"],"0$1"]],"0"],MD:["373","00","(?:[235-7]\\d|[89]0)\\d{6}",[8],[["(\\d{3})(\\d{5})","$1 $2",["[89]"],"0$1"],["(\\d{2})(\\d{3})(\\d{3})","$1 $2 $3",["22|3"],"0$1"],["(\\d{3})(\\d{2})(\\d{3})","$1 $2 $3",["[25-7]"],"0$1"]],"0"],ME:["382","00","(?:20|[3-79]\\d)\\d{6}|80\\d{6,7}",[8,9],[["(\\d{2})(\\d{3})(\\d{3,4})","$1 $2 $3",["[2-9]"],"0$1"]],"0"],MF:["590","00","7090\\d{5}|(?:[56]9|[89]\\d)\\d{7}",[9],0,"0",0,0,0,0,0,[["(?:59(?:0(?:[0-589]\\d|6[0-689]|7[07-9])|87\\d)|80[6-9]\\d\\d)\\d{4}"],["(?:69(?:0\\d\\d|1(?:2[2-9]|3[0-5]))|7090[0-4])\\d{4}"],["80[0-5]\\d{6}"],["8[129]\\d{7}"],0,0,0,0,["9(?:(?:39[5-7]|76[018])\\d|475[0-6])\\d{4}"]]],MG:["261","00","[23]\\d{8}",[9],[["(\\d{2})(\\d{2})(\\d{3})(\\d{2})","$1 $2 $3 $4",["[23]"],"0$1"]],"0",0,"([24-9]\\d{6})$|0","20$1"],MH:["692","011","329\\d{4}|(?:[256]\\d|45)\\d{5}",[7],[["(\\d{3})(\\d{4})","$1-$2",["[2-6]"]]],"1"],MK:["389","00","[2-578]\\d{7}",[8],[["(\\d)(\\d{3})(\\d{4})","$1 $2 $3",["2|34[47]|4(?:[37]7|5[47]|64)"],"0$1"],["(\\d{2})(\\d{3})(\\d{3})","$1 $2 $3",["[347]"],"0$1"],["(\\d{3})(\\d)(\\d{2})(\\d{2})","$1 $2 $3 $4",["[58]"],"0$1"]],"0"],ML:["223","00","[24-9]\\d{7}",[8],[["(\\d{2})(\\d{2})(\\d{2})(\\d{2})","$1 $2 $3 $4",["[24-9]"]]]],MM:["95","00","1\\d{5,7}|95\\d{6}|(?:[4-7]|9[0-46-9])\\d{6,8}|(?:2|8\\d)\\d{5,8}",[6,7,8,9,10],[["(\\d)(\\d{2})(\\d{3})","$1 $2 $3",["16|2"],"0$1"],["(\\d{2})(\\d{2})(\\d{3})","$1 $2 $3",["4(?:[2-46]|5[3-5])|5|6(?:[1-689]|7[235-7])|7(?:[0-4]|5[2-7])|8[1-5]|(?:60|86)[23]"],"0$1"],["(\\d)(\\d{3})(\\d{3,4})","$1 $2 $3",["[12]|452|678|86","[12]|452|6788|86"],"0$1"],["(\\d{2})(\\d{3})(\\d{3,4})","$1 $2 $3",["[4-7]|8[1-35]"],"0$1"],["(\\d)(\\d{3})(\\d{4,6})","$1 $2 $3",["9(?:2[0-4]|[35-9]|4[137-9])"],"0$1"],["(\\d)(\\d{4})(\\d{4})","$1 $2 $3",["2"],"0$1"],["(\\d{3})(\\d{3})(\\d{4})","$1 $2 $3",["8"],"0$1"],["(\\d)(\\d{3})(\\d{3})(\\d{3})","$1 $2 $3 $4",["92"],"0$1"],["(\\d)(\\d{5})(\\d{4})","$1 $2 $3",["9"],"0$1"]],"0"],MN:["976","001","[12]\\d{7,9}|[5-9]\\d{7}",[8,9,10],[["(\\d{2})(\\d{2})(\\d{4})","$1 $2 $3",["11|2[16]"],"0$1"],["(\\d{4})(\\d{4})","$1 $2",["[5-9]"]],["(\\d{3})(\\d{5,6})","$1 $2",["[12]2[1-3]"],"0$1"],["(\\d{4})(\\d{5,6})","$1 $2",["[12](?:27|3[2-8]|4[2-68]|5[1-4689])","[12](?:27|3[2-8]|4[2-68]|5[1-4689])[0-3]"],"0$1"],["(\\d{5})(\\d{4,5})","$1 $2",["[12]"],"0$1"]],"0"],MO:["853","00","0800\\d{3}|(?:28|[68]\\d)\\d{6}",[7,8],[["(\\d{4})(\\d{3})","$1 $2",["0"]],["(\\d{4})(\\d{4})","$1 $2",["[268]"]]]],MP:["1","011","[58]\\d{9}|(?:67|90)0\\d{7}",[10],0,"1",0,"([2-9]\\d{6})$|1","670$1",0,"670"],MQ:["596","00","7091\\d{5}|(?:[56]9|[89]\\d)\\d{7}",[9],[["(\\d{3})(\\d{2})(\\d{2})(\\d{2})","$1 $2 $3 $4",["[5-79]|8(?:0[6-9]|[36])"],"0$1"],["(\\d{3})(\\d{2})(\\d{2})(\\d{2})","$1 $2 $3 $4",["8"],"0$1"]],"0"],MR:["222","00","800\\d{5}|(?:[2-4]\\d|77)\\d{6}",[8],[["(\\d{2})(\\d{2})(\\d{2})(\\d{2})","$1 $2 $3 $4",["[2-478]"]]]],MS:["1","011","(?:[58]\\d\\d|664|900)\\d{7}",[10],0,"1",0,"([34]\\d{6})$|1","664$1",0,"664"],MT:["356","00","3550\\d{4}|(?:[2579]\\d\\d|800)\\d{5}",[8],[["(\\d{4})(\\d{4})","$1 $2",["[2357-9]"]]]],MU:["230","0(?:0|[24-7]0|3[03])","(?:[57]|8\\d\\d)\\d{7}|[2-468]\\d{6}",[7,8,10],[["(\\d{3})(\\d{4})","$1 $2",["[2-46]|8[013]"]],["(\\d{4})(\\d{4})","$1 $2",["[57]"]],["(\\d{5})(\\d{5})","$1 $2",["8"]]],0,0,0,0,0,0,0,"020"],MV:["960","0(?:0|19)","(?:800|9[0-57-9]\\d)\\d{7}|[34679]\\d{6}",[7,10],[["(\\d{3})(\\d{4})","$1-$2",["[34679]"]],["(\\d{3})(\\d{3})(\\d{4})","$1 $2 $3",["[89]"]]],0,0,0,0,0,0,0,"00"],MW:["265","00","(?:[1289]\\d|31|77)\\d{7}|1\\d{6}",[7,9],[["(\\d)(\\d{3})(\\d{3})","$1 $2 $3",["1[2-9]"],"0$1"],["(\\d{3})(\\d{2})(\\d{2})(\\d{2})","$1 $2 $3 $4",["[1-37-9]"],"0$1"]],"0"],MX:["52","0[09]","[2-9]\\d{9}",[10],[["(\\d{2})(\\d{4})(\\d{4})","$1 $2 $3",["33|5[56]|81"]],["(\\d{3})(\\d{3})(\\d{4})","$1 $2 $3",["[2-9]"]]],0,0,0,0,0,0,0,"00"],MY:["60","00","1\\d{8,9}|(?:3\\d|[4-9])\\d{7}",[8,9,10],[["(\\d)(\\d{3})(\\d{4})","$1-$2 $3",["[4-79]"],"0$1"],["(\\d{2})(\\d{3})(\\d{3,4})","$1-$2 $3",["1(?:[02469]|[378][1-9]|53)|8","1(?:[02469]|[37][1-9]|53|8(?:[1-46-9]|5[7-9]))|8"],"0$1"],["(\\d)(\\d{4})(\\d{4})","$1-$2 $3",["3"],"0$1"],["(\\d)(\\d{3})(\\d{2})(\\d{4})","$1-$2-$3-$4",["1(?:[367]|80)"]],["(\\d{3})(\\d{3})(\\d{4})","$1-$2 $3",["15"],"0$1"],["(\\d{2})(\\d{4})(\\d{4})","$1-$2 $3",["1"],"0$1"]],"0"],MZ:["258","00","(?:2|8\\d)\\d{7}",[8,9],[["(\\d{2})(\\d{3})(\\d{3,4})","$1 $2 $3",["2|8[2-9]"]],["(\\d{3})(\\d{3})(\\d{3})","$1 $2 $3",["8"]]]],NA:["264","00","[68]\\d{7,8}",[8,9],[["(\\d{2})(\\d{3})(\\d{3})","$1 $2 $3",["88"],"0$1"],["(\\d{2})(\\d{3})(\\d{3,4})","$1 $2 $3",["6"],"0$1"],["(\\d{3})(\\d{3})(\\d{3})","$1 $2 $3",["87"],"0$1"],["(\\d{2})(\\d{3})(\\d{4})","$1 $2 $3",["8"],"0$1"]],"0"],NC:["687","00","(?:050|[2-57-9]\\d\\d)\\d{3}",[6],[["(\\d{2})(\\d{2})(\\d{2})","$1.$2.$3",["[02-57-9]"]]]],NE:["227","00","[027-9]\\d{7}",[8],[["(\\d{2})(\\d{3})(\\d{3})","$1 $2 $3",["08"]],["(\\d{2})(\\d{2})(\\d{2})(\\d{2})","$1 $2 $3 $4",["[089]|2[013]|7[0467]"]]]],NF:["672","00","[13]\\d{5}",[6],[["(\\d{2})(\\d{4})","$1 $2",["1[0-3]"]],["(\\d)(\\d{5})","$1 $2",["[13]"]]],0,0,"([0-258]\\d{4})$","3$1"],NG:["234","009","(?:20|9\\d)\\d{8}|[78]\\d{9,13}",[10,11,12,13,14],[["(\\d{3})(\\d{3})(\\d{3,4})","$1 $2 $3",["[7-9]"],"0$1"],["(\\d{3})(\\d{3})(\\d{4})","$1 $2 $3",["20[129]"],"0$1"],["(\\d{4})(\\d{2})(\\d{4})","$1 $2 $3",["2"],"0$1"],["(\\d{3})(\\d{4})(\\d{4,5})","$1 $2 $3",["[78]"],"0$1"],["(\\d{3})(\\d{5})(\\d{5,6})","$1 $2 $3",["[78]"],"0$1"]],"0"],NI:["505","00","(?:1800|[25-8]\\d{3})\\d{4}",[8],[["(\\d{4})(\\d{4})","$1 $2",["[125-8]"]]]],NL:["31","00","(?:[124-7]\\d\\d|3(?:[02-9]\\d|1[0-8]))\\d{6}|8\\d{6,9}|9\\d{6,10}|1\\d{4,5}",[5,6,7,8,9,10,11],[["(\\d{3})(\\d{4,7})","$1 $2",["[89]0"],"0$1"],["(\\d{2})(\\d{7})","$1 $2",["66"],"0$1"],["(\\d)(\\d{8})","$1 $2",["6"],"0$1"],["(\\d{3})(\\d{3})(\\d{3})","$1 $2 $3",["1[16-8]|2[259]|3[124]|4[17-9]|5[124679]"],"0$1"],["(\\d{2})(\\d{3})(\\d{4})","$1 $2 $3",["[1-578]|91"],"0$1"],["(\\d{3})(\\d{3})(\\d{5})","$1 $2 $3",["9"],"0$1"]],"0"],NO:["47","00","(?:0|[2-9]\\d{3})\\d{4}",[5,8],[["(\\d{3})(\\d{2})(\\d{3})","$1 $2 $3",["8"]],["(\\d{2})(\\d{2})(\\d{2})(\\d{2})","$1 $2 $3 $4",["[2-79]"]]],0,0,0,0,0,"[02-689]|7[0-8]"],NP:["977","00","(?:1\\d|9)\\d{9}|[1-9]\\d{7}",[8,10,11],[["(\\d)(\\d{7})","$1-$2",["1[2-6]"],"0$1"],["(\\d{2})(\\d{6})","$1-$2",["1[01]|[2-8]|9(?:[1-59]|[67][2-6])"],"0$1"],["(\\d{3})(\\d{7})","$1-$2",["9"]]],"0"],NR:["674","00","(?:222|444|(?:55|8\\d)\\d|666|777|999)\\d{4}",[7],[["(\\d{3})(\\d{4})","$1 $2",["[24-9]"]]]],NU:["683","00","(?:[4-7]|888\\d)\\d{3}",[4,7],[["(\\d{3})(\\d{4})","$1 $2",["8"]]]],NZ:["64","0(?:0|161)","11\\d{8,12}|[29]\\d{7,9}|(?:[34]\\d|6[0-35-9])\\d{6}|50\\d{5}(?:\\d{2,3})?|7\\d{7,8}|8\\d{4,9}",[5,6,7,8,9,10,11,12,13,14],[["(\\d{2})(\\d{3,8})","$1 $2",["8[1-79]"],"0$1"],["(\\d{3})(\\d{2})(\\d{2,3})","$1 $2 $3",["50[036-8]|8|90","50(?:[0367]|88)|8|90"],"0$1"],["(\\d)(\\d{3})(\\d{4})","$1 $2 $3",["24|[346]|7[2-57-9]|9[2-9]"],"0$1"],["(\\d{3})(\\d{3})(\\d{3,4})","$1 $2 $3",["2(?:10|74)|[589]"],"0$1"],["(\\d{2})(\\d{3,4})(\\d{4})","$1 $2 $3",["2[028]"],"0$1"],["(\\d{2})(\\d{3})(\\d{3})(\\d{2,6})","$1 $2 $3 $4",["1"],"0$1"],["(\\d{2})(\\d{3})(\\d{3,5})","$1 $2 $3",["2(?:[169]|7[0-35-9])|7"],"0$1"]],"0",0,0,0,0,0,0,"00"],OM:["968","00","(?:1505|[279]\\d{3}|500)\\d{4}|800\\d{5,6}",[7,8,9],[["(\\d{3})(\\d{4,6})","$1 $2",["[58]"]],["(\\d{2})(\\d{6})","$1 $2",["2"]],["(\\d{4})(\\d{4})","$1 $2",["[179]"]]]],PA:["507","00","(?:00800|8\\d{3})\\d{6}|[68]\\d{7}|[1-57-9]\\d{6}",[7,8,10,11],[["(\\d{3})(\\d{4})","$1-$2",["[1-57-9]"]],["(\\d{4})(\\d{4})","$1-$2",["[68]"]],["(\\d{3})(\\d{3})(\\d{4})","$1 $2 $3",["8"]]]],PE:["51","00|19(?:1[124]|77|90)00","(?:[14-8]|9\\d)\\d{7}",[8,9],[["(\\d{3})(\\d{5})","$1 $2",["80"],"(0$1)"],["(\\d)(\\d{7})","$1 $2",["1"],"(0$1)"],["(\\d{2})(\\d{6})","$1 $2",["[4-8]"],"(0$1)"],["(\\d{3})(\\d{3})(\\d{3})","$1 $2 $3",["9"]]],"0",0,0,0,0,0,0,"00"," Anexo "],PF:["689","00","4\\d{5}(?:\\d{2})?|8\\d{7,8}",[6,8,9],[["(\\d{2})(\\d{2})(\\d{2})","$1 $2 $3",["44"]],["(\\d{2})(\\d{2})(\\d{2})(\\d{2})","$1 $2 $3 $4",["4|8[7-9]"]],["(\\d{3})(\\d{2})(\\d{2})(\\d{2})","$1 $2 $3 $4",["8"]]]],PG:["675","00|140[1-3]","(?:180|[78]\\d{3})\\d{4}|(?:[2-589]\\d|64)\\d{5}",[7,8],[["(\\d{3})(\\d{4})","$1 $2",["18|[2-69]|85[02-46-9]"]],["(\\d{4})(\\d{4})","$1 $2",["[78]"]]],0,0,0,0,0,0,0,"00"],PH:["63","00","(?:[2-7]|9\\d)\\d{8}|2\\d{5}|(?:1800|8)\\d{7,9}",[6,8,9,10,11,12,13],[["(\\d)(\\d{5})","$1 $2",["2"],"(0$1)"],["(\\d{4})(\\d{4,6})","$1 $2",["3(?:23|39|46)|4(?:2[3-6]|[35]9|4[26]|76)|544|88[245]|(?:52|64|86)2","3(?:230|397|461)|4(?:2(?:35|[46]4|51)|396|4(?:22|63)|59[347]|76[15])|5(?:221|446)|642[23]|8(?:622|8(?:[24]2|5[13]))"],"(0$1)"],["(\\d{5})(\\d{4})","$1 $2",["346|4(?:27|9[35])|883","3469|4(?:279|9(?:30|56))|8834"],"(0$1)"],["(\\d)(\\d{4})(\\d{4})","$1 $2 $3",["2"],"(0$1)"],["(\\d{2})(\\d{3})(\\d{4})","$1 $2 $3",["[3-7]|8[2-8]"],"(0$1)"],["(\\d{3})(\\d{3})(\\d{4})","$1 $2 $3",["[89]"],"0$1"],["(\\d{4})(\\d{3})(\\d{4})","$1 $2 $3",["1"]],["(\\d{4})(\\d{1,2})(\\d{3})(\\d{4})","$1 $2 $3 $4",["1"]]],"0"],PK:["92","00","122\\d{6}|[24-8]\\d{10,11}|9(?:[013-9]\\d{8,10}|2(?:1\\d\\d|2(?:[06-8]\\d|1[01]))\\d{7})|(?:[2-8]\\d{3}|92(?:[0-7]\\d|8[1-9]))\\d{6}|[24-9]\\d{8}|[89]\\d{7}",[8,9,10,11,12],[["(\\d{3})(\\d{3})(\\d{2,7})","$1 $2 $3",["[89]0"],"0$1"],["(\\d{4})(\\d{5})","$1 $2",["1"]],["(\\d{3})(\\d{6,7})","$1 $2",["2(?:3[2358]|4[2-4]|9[2-8])|45[3479]|54[2-467]|60[468]|72[236]|8(?:2[2-689]|3[23578]|4[3478]|5[2356])|9(?:2[2-8]|3[27-9]|4[2-6]|6[3569]|9[25-8])","9(?:2[3-8]|98)|(?:2(?:3[2358]|4[2-4]|9[2-8])|45[3479]|54[2-467]|60[468]|72[236]|8(?:2[2-689]|3[23578]|4[3478]|5[2356])|9(?:22|3[27-9]|4[2-6]|6[3569]|9[25-7]))[2-9]"],"(0$1)"],["(\\d{2})(\\d{7,8})","$1 $2",["(?:2[125]|4[0-246-9]|5[1-35-7]|6[1-8]|7[14]|8[16]|91)[2-9]"],"(0$1)"],["(\\d{5})(\\d{5})","$1 $2",["58"],"(0$1)"],["(\\d{3})(\\d{7})","$1 $2",["3"],"0$1"],["(\\d{2})(\\d{3})(\\d{3})(\\d{3})","$1 $2 $3 $4",["2[125]|4[0-246-9]|5[1-35-7]|6[1-8]|7[14]|8[16]|91"],"(0$1)"],["(\\d{3})(\\d{3})(\\d{3})(\\d{3})","$1 $2 $3 $4",["[24-9]"],"(0$1)"]],"0"],PL:["48","00","(?:6|8\\d\\d)\\d{7}|[1-9]\\d{6}(?:\\d{2})?|[26]\\d{5}",[6,7,8,9,10],[["(\\d{5})","$1",["19"]],["(\\d{3})(\\d{3})","$1 $2",["11|20|64"]],["(\\d{2})(\\d{2})(\\d{3})","$1 $2 $3",["30|(?:1[2-8]|2[2-69]|3[2-4]|4[1-468]|5[24-689]|6[1-3578]|7[14-7]|8[1-79]|9[145])1","30|(?:1[2-8]|2[2-69]|3[2-4]|4[1-468]|5[24-689]|6[1-3578]|7[14-7]|8[1-79]|9[145])19"]],["(\\d{3})(\\d{2})(\\d{2,3})","$1 $2 $3",["64"]],["(\\d{3})(\\d{3})(\\d{3})","$1 $2 $3",["21|39|45|5[0137]|6[0469]|7[02389]|8(?:0[14]|8)"]],["(\\d{2})(\\d{3})(\\d{2})(\\d{2})","$1 $2 $3 $4",["1[2-8]|[2-7]|8[1-79]|9[145]"]],["(\\d{3})(\\d{3})(\\d{3,4})","$1 $2 $3",["8"]]]],PM:["508","00","[78]\\d{8}|[2-9]\\d{5}",[6,9],[["(\\d{2})(\\d{2})(\\d{2})","$1 $2 $3",["[2-9]"],"0$1"],["(\\d{3})(\\d{3})(\\d{3})","$1 $2 $3",["7"]],["(\\d{3})(\\d{2})(\\d{2})(\\d{2})","$1 $2 $3 $4",["8"],"0$1"]],"0"],PR:["1","011","(?:[589]\\d\\d|787)\\d{7}",[10],0,"1",0,0,0,0,"787|939"],PS:["970","00","[2489]2\\d{6}|(?:1\\d|5)\\d{8}",[8,9,10],[["(\\d)(\\d{3})(\\d{4})","$1 $2 $3",["[2489]"],"0$1"],["(\\d{3})(\\d{3})(\\d{3})","$1 $2 $3",["5"],"0$1"],["(\\d{4})(\\d{3})(\\d{3})","$1 $2 $3",["1"]]],"0"],PT:["351","00","1693\\d{5}|(?:[26-9]\\d|30)\\d{7}",[9],[["(\\d{2})(\\d{3})(\\d{4})","$1 $2 $3",["2[12]"]],["(\\d{3})(\\d{3})(\\d{3})","$1 $2 $3",["16|[236-9]"]]]],PW:["680","01[12]","(?:[24-8]\\d\\d|345|900)\\d{4}",[7],[["(\\d{3})(\\d{4})","$1 $2",["[2-9]"]]]],PY:["595","00","[36-8]\\d{5,8}|4\\d{6,8}|59\\d{6}|9\\d{5,10}|(?:2\\d|5[0-8])\\d{6,7}",[6,7,8,9,10,11],[["(\\d{3})(\\d{3,6})","$1 $2",["[2-9]0"],"0$1"],["(\\d{2})(\\d{5})","$1 $2",["3[289]|4[246-8]|61|7[1-3]|8[1-36]"],"(0$1)"],["(\\d{3})(\\d{4,5})","$1 $2",["2[279]|3[13-5]|4[359]|5|6(?:[34]|7[1-46-8])|7[46-8]|85"],"(0$1)"],["(\\d{2})(\\d{3})(\\d{3,4})","$1 $2 $3",["2[14-68]|3[26-9]|4[1246-8]|6(?:1|75)|7[1-35]|8[1-36]"],"(0$1)"],["(\\d{2})(\\d{3})(\\d{4})","$1 $2 $3",["87"]],["(\\d{3})(\\d{6})","$1 $2",["9(?:[5-79]|8[1-8])"],"0$1"],["(\\d{3})(\\d{3})(\\d{3})","$1 $2 $3",["[2-8]"],"0$1"],["(\\d{4})(\\d{3})(\\d{4})","$1 $2 $3",["9"]]],"0"],QA:["974","00","800\\d{4}|(?:2|800)\\d{6}|(?:0080|[3-7])\\d{7}",[7,8,9,11],[["(\\d{3})(\\d{4})","$1 $2",["2[136]|8"]],["(\\d{4})(\\d{4})","$1 $2",["[3-7]"]]]],RE:["262","00","709\\d{6}|(?:26|[689]\\d)\\d{7}",[9],[["(\\d{3})(\\d{2})(\\d{2})(\\d{2})","$1 $2 $3 $4",["[26-9]"],"0$1"]],"0",0,0,0,0,0,[["2631[0-6]\\d{4}|26(?:2\\d|30|88)\\d{5}"],["(?:69(?:2\\d\\d|3(?:[06][0-6]|1[0-3]|2[0-2]|3[0-39]|4\\d|5[0-5]|7[0-37]|8[0-8]|9[0-479]))|7092[0-3])\\d{4}"],["80\\d{7}"],["89[1-37-9]\\d{6}"],0,0,0,0,["9(?:399[0-3]|479[0-6]|76(?:2[278]|3[0-37]))\\d{4}"],["8(?:1[019]|2[0156]|84|90)\\d{6}"]]],RO:["40","00","(?:[2378]\\d|90)\\d{7}|[23]\\d{5}",[6,9],[["(\\d{3})(\\d{3})","$1 $2",["2[3-6]","2[3-6]\\d9"],"0$1"],["(\\d{2})(\\d{4})","$1 $2",["219|31"],"0$1"],["(\\d{2})(\\d{3})(\\d{4})","$1 $2 $3",["[23]1"],"0$1"],["(\\d{3})(\\d{3})(\\d{3})","$1 $2 $3",["[237-9]"],"0$1"]],"0",0,0,0,0,0,0,0," int "],RS:["381","00","38[02-9]\\d{6,9}|6\\d{7,9}|90\\d{4,8}|38\\d{5,6}|(?:7\\d\\d|800)\\d{3,9}|(?:[12]\\d|3[0-79])\\d{5,10}",[6,7,8,9,10,11,12],[["(\\d{3})(\\d{3,9})","$1 $2",["(?:2[389]|39)0|[7-9]"],"0$1"],["(\\d{2})(\\d{5,10})","$1 $2",["[1-36]"],"0$1"]],"0"],RU:["7","810","8\\d{13}|[347-9]\\d{9}",[10,14],[["(\\d{4})(\\d{2})(\\d{2})(\\d{2})","$1 $2 $3 $4",["7(?:1[0-8]|2[1-9])","7(?:1(?:[0-356]2|4[29]|7|8[27])|2(?:1[23]|[2-9]2))","7(?:1(?:[0-356]2|4[29]|7|8[27])|2(?:13[03-69]|62[013-9]))|72[1-57-9]2"],"8 ($1)",1],["(\\d{5})(\\d)(\\d{2})(\\d{2})","$1 $2 $3 $4",["7(?:1[0-68]|2[1-9])","7(?:1(?:[06][3-6]|[18]|2[35]|[3-5][3-5])|2(?:[13][3-5]|[24-689]|7[457]))","7(?:1(?:0(?:[356]|4[023])|[18]|2(?:3[013-9]|5)|3[45]|43[013-79]|5(?:3[1-8]|4[1-7]|5)|6(?:3[0-35-9]|[4-6]))|2(?:1(?:3[178]|[45])|[24-689]|3[35]|7[457]))|7(?:14|23)4[0-8]|71(?:33|45)[1-79]"],"8 ($1)",1],["(\\d{3})(\\d{3})(\\d{4})","$1 $2 $3",["7"],"8 ($1)",1],["(\\d{3})(\\d{3})(\\d{2})(\\d{2})","$1 $2-$3-$4",["[349]|8(?:[02-7]|1[1-8])"],"8 ($1)",1],["(\\d{4})(\\d{4})(\\d{3})(\\d{3})","$1 $2 $3 $4",["8"],"8 ($1)"]],"8",0,0,0,0,"[3489]",0,"8~10"],RW:["250","00","(?:06|[27]\\d\\d|[89]00)\\d{6}",[8,9],[["(\\d{2})(\\d{2})(\\d{2})(\\d{2})","$1 $2 $3 $4",["0"]],["(\\d{3})(\\d{3})(\\d{3})","$1 $2 $3",["2"]],["(\\d{3})(\\d{3})(\\d{3})","$1 $2 $3",["[7-9]"],"0$1"]],"0"],SA:["966","00","(?:[15]\\d|800|92)\\d{7}",[9,10],[["(\\d{4})(\\d{5})","$1 $2",["9"]],["(\\d{2})(\\d{3})(\\d{4})","$1 $2 $3",["1"],"0$1"],["(\\d{2})(\\d{3})(\\d{4})","$1 $2 $3",["5"],"0$1"],["(\\d{3})(\\d{3})(\\d{4})","$1 $2 $3",["8"]]],"0"],SB:["677","0[01]","[6-9]\\d{6}|[1-6]\\d{4}",[5,7],[["(\\d{2})(\\d{5})","$1 $2",["6[89]|7|8[4-9]|9(?:[0-8]|9[0-8])"]]]],SC:["248","010|0[0-2]","(?:[2489]\\d|64)\\d{5}",[7],[["(\\d)(\\d{3})(\\d{3})","$1 $2 $3",["[246]|9[57]"]]],0,0,0,0,0,0,0,"00"],SD:["249","00","[19]\\d{8}",[9],[["(\\d{2})(\\d{3})(\\d{4})","$1 $2 $3",["[19]"],"0$1"]],"0"],SE:["46","00","(?:[26]\\d\\d|9)\\d{9}|[1-9]\\d{8}|[1-689]\\d{7}|[1-4689]\\d{6}|2\\d{5}",[6,7,8,9,10,12],[["(\\d{2})(\\d{2,3})(\\d{2})","$1-$2 $3",["20"],"0$1",0,"$1 $2 $3"],["(\\d{3})(\\d{4})","$1-$2",["9(?:00|39|44|9)"],"0$1",0,"$1 $2"],["(\\d{2})(\\d{3})(\\d{2})","$1-$2 $3",["[12][136]|3[356]|4[0246]|6[03]|90[1-9]"],"0$1",0,"$1 $2 $3"],["(\\d)(\\d{2,3})(\\d{2})(\\d{2})","$1-$2 $3 $4",["8"],"0$1",0,"$1 $2 $3 $4"],["(\\d{3})(\\d{2,3})(\\d{2})","$1-$2 $3",["1[2457]|2(?:[247-9]|5[0138])|3[0247-9]|4[1357-9]|5[0-35-9]|6(?:[125689]|4[02-57]|7[0-2])|9(?:[125-8]|3[02-5]|4[0-3])"],"0$1",0,"$1 $2 $3"],["(\\d{3})(\\d{2,3})(\\d{3})","$1-$2 $3",["9(?:00|39|44)"],"0$1",0,"$1 $2 $3"],["(\\d{2})(\\d{2,3})(\\d{2})(\\d{2})","$1-$2 $3 $4",["1[13689]|2[0136]|3[1356]|4[0246]|54|6[03]|90[1-9]"],"0$1",0,"$1 $2 $3 $4"],["(\\d{2})(\\d{3})(\\d{2})(\\d{2})","$1-$2 $3 $4",["10|7"],"0$1",0,"$1 $2 $3 $4"],["(\\d)(\\d{3})(\\d{3})(\\d{2})","$1-$2 $3 $4",["8"],"0$1",0,"$1 $2 $3 $4"],["(\\d{3})(\\d{2})(\\d{2})(\\d{2})","$1-$2 $3 $4",["[13-5]|2(?:[247-9]|5[0138])|6(?:[124-689]|7[0-2])|9(?:[125-8]|3[02-5]|4[0-3])"],"0$1",0,"$1 $2 $3 $4"],["(\\d{3})(\\d{2})(\\d{2})(\\d{3})","$1-$2 $3 $4",["9"],"0$1",0,"$1 $2 $3 $4"],["(\\d{3})(\\d{2})(\\d{3})(\\d{2})(\\d{2})","$1-$2 $3 $4 $5",["[26]"],"0$1",0,"$1 $2 $3 $4 $5"]],"0"],SG:["65","0[0-3]\\d","(?:(?:1\\d|8)\\d\\d|7000)\\d{7}|[3689]\\d{7}",[8,10,11],[["(\\d{4})(\\d{4})","$1 $2",["[369]|8(?:0[1-9]|[1-9])"]],["(\\d{3})(\\d{3})(\\d{4})","$1 $2 $3",["8"]],["(\\d{4})(\\d{4})(\\d{3})","$1 $2 $3",["7"]],["(\\d{4})(\\d{3})(\\d{4})","$1 $2 $3",["1"]]]],SH:["290","00","(?:[2569]\\d|8)\\d{3}",[4,5],0,0,0,0,0,0,"[2569]"],SI:["386","00|10(?:22|66|88|99)","[1-7]\\d{7}|8\\d{4,7}|90\\d{4,6}",[5,6,7,8],[["(\\d{2})(\\d{3,6})","$1 $2",["8[09]|9"],"0$1"],["(\\d{3})(\\d{5})","$1 $2",["59|8"],"0$1"],["(\\d{2})(\\d{3})(\\d{3})","$1 $2 $3",["[37][01]|4[013]|51|6"],"0$1"],["(\\d)(\\d{3})(\\d{2})(\\d{2})","$1 $2 $3 $4",["[1-57]"],"(0$1)"]],"0",0,0,0,0,0,0,"00"],SJ:["47","00","0\\d{4}|(?:[489]\\d|79)\\d{6}",[5,8],0,0,0,0,0,0,"79"],SK:["421","00","[2-689]\\d{8}|[2-59]\\d{6}|[2-5]\\d{5}",[6,7,9],[["(\\d)(\\d{2})(\\d{3,4})","$1 $2 $3",["21"],"0$1"],["(\\d{2})(\\d{2})(\\d{2,3})","$1 $2 $3",["[3-5][1-8]1","[3-5][1-8]1[67]"],"0$1"],["(\\d)(\\d{3})(\\d{3})(\\d{2})","$1 $2 $3 $4",["2"],"0$1"],["(\\d{3})(\\d{3})(\\d{3})","$1 $2 $3",["[689]"],"0$1"],["(\\d{2})(\\d{3})(\\d{2})(\\d{2})","$1 $2 $3 $4",["[3-5]"],"0$1"]],"0"],SL:["232","00","(?:[237-9]\\d|66)\\d{6}",[8],[["(\\d{2})(\\d{6})","$1 $2",["[236-9]"],"(0$1)"]],"0"],SM:["378","00","(?:0549|[5-7]\\d)\\d{6}",[8,10],[["(\\d{2})(\\d{2})(\\d{2})(\\d{2})","$1 $2 $3 $4",["[5-7]"]],["(\\d{4})(\\d{6})","$1 $2",["0"]]],0,0,"([89]\\d{5})$","0549$1"],SN:["221","00","(?:[378]\\d|93)\\d{7}",[9],[["(\\d{3})(\\d{2})(\\d{2})(\\d{2})","$1 $2 $3 $4",["8"]],["(\\d{2})(\\d{3})(\\d{2})(\\d{2})","$1 $2 $3 $4",["[379]"]]]],SO:["252","00","[346-9]\\d{8}|[12679]\\d{7}|[1-5]\\d{6}|[1348]\\d{5}",[6,7,8,9],[["(\\d{2})(\\d{4})","$1 $2",["8[125]"]],["(\\d{6})","$1",["[134]"]],["(\\d)(\\d{6})","$1 $2",["[15]|2[0-79]|3[0-46-8]|4[0-7]"]],["(\\d{2})(\\d{5,7})","$1 $2",["1|28|9[2-9]"]],["(\\d)(\\d{7})","$1 $2",["[267]|904"]],["(\\d{2})(\\d{3})(\\d{4})","$1 $2 $3",["[346-9]"]]],"0"],SR:["597","00","(?:[2-5]|[6-9]\\d)\\d{5}",[6,7],[["(\\d{2})(\\d{2})(\\d{2})","$1-$2-$3",["56"]],["(\\d{3})(\\d{3})","$1-$2",["[2-5]"]],["(\\d{3})(\\d{4})","$1-$2",["[6-9]"]]]],SS:["211","00","[19]\\d{8}",[9],[["(\\d{3})(\\d{3})(\\d{3})","$1 $2 $3",["[19]"],"0$1"]],"0"],ST:["239","00","(?:22|9\\d)\\d{5}",[7],[["(\\d{3})(\\d{4})","$1 $2",["[29]"]]]],SV:["503","00","[25-7]\\d{7}|(?:80\\d|900)\\d{4}(?:\\d{4})?",[7,8,11],[["(\\d{3})(\\d{4})","$1 $2",["[89]"]],["(\\d{4})(\\d{4})","$1 $2",["[25-7]"]],["(\\d{3})(\\d{4})(\\d{4})","$1 $2 $3",["[89]"]]]],SX:["1","011","7215\\d{6}|(?:[58]\\d\\d|900)\\d{7}",[10],0,"1",0,"(5\\d{6})$|1","721$1",0,"721"],SY:["963","00","[1-359]\\d{8}|[1-5]\\d{7}",[8,9],[["(\\d{2})(\\d{3})(\\d{3,4})","$1 $2 $3",["[1-4]|5[1-3]"],"0$1",1],["(\\d{3})(\\d{3})(\\d{3})","$1 $2 $3",["[59]"],"0$1",1]],"0"],SZ:["268","00","0800\\d{4}|(?:[237]\\d|900)\\d{6}",[8,9],[["(\\d{4})(\\d{4})","$1 $2",["[0237]"]],["(\\d{5})(\\d{4})","$1 $2",["9"]]]],TA:["290","00","8\\d{3}",[4],0,0,0,0,0,0,"8"],TC:["1","011","(?:[58]\\d\\d|649|900)\\d{7}",[10],0,"1",0,"([2-479]\\d{6})$|1","649$1",0,"649"],TD:["235","00|16","(?:22|[3689]\\d|77)\\d{6}",[8],[["(\\d{2})(\\d{2})(\\d{2})(\\d{2})","$1 $2 $3 $4",["[236-9]"]]],0,0,0,0,0,0,0,"00"],TG:["228","00","[279]\\d{7}",[8],[["(\\d{2})(\\d{2})(\\d{2})(\\d{2})","$1 $2 $3 $4",["[279]"]]]],TH:["66","00[1-9]","(?:001800|[2-57]|[689]\\d)\\d{7}|1\\d{7,9}",[8,9,10,13],[["(\\d)(\\d{3})(\\d{4})","$1 $2 $3",["2"],"0$1"],["(\\d{2})(\\d{3})(\\d{3,4})","$1 $2 $3",["[13-9]"],"0$1"],["(\\d{4})(\\d{3})(\\d{3})","$1 $2 $3",["1"]]],"0"],TJ:["992","810","(?:[0-57-9]\\d|66)\\d{7}",[9],[["(\\d{6})(\\d)(\\d{2})","$1 $2 $3",["331","3317"]],["(\\d{3})(\\d{2})(\\d{4})","$1 $2 $3",["44[02-479]|[34]7"]],["(\\d{4})(\\d)(\\d{4})","$1 $2 $3",["3(?:[1245]|3[12])"]],["(\\d{2})(\\d{3})(\\d{4})","$1 $2 $3",["\\d"]]],0,0,0,0,0,0,0,"8~10"],TK:["690","00","[2-47]\\d{3,6}",[4,5,6,7]],TL:["670","00","7\\d{7}|(?:[2-47]\\d|[89]0)\\d{5}",[7,8],[["(\\d{3})(\\d{4})","$1 $2",["[2-489]|70"]],["(\\d{4})(\\d{4})","$1 $2",["7"]]]],TM:["993","810","[1-7]\\d{7}",[8],[["(\\d{2})(\\d{2})(\\d{2})(\\d{2})","$1 $2-$3-$4",["12"],"(8 $1)"],["(\\d{3})(\\d)(\\d{2})(\\d{2})","$1 $2-$3-$4",["[1-5]"],"(8 $1)"],["(\\d{2})(\\d{6})","$1 $2",["[67]"],"8 $1"]],"8",0,0,0,0,0,0,"8~10"],TN:["216","00","[2-57-9]\\d{7}",[8],[["(\\d{2})(\\d{3})(\\d{3})","$1 $2 $3",["[2-57-9]"]]]],TO:["676","00","(?:0800|(?:[5-8]\\d\\d|999)\\d)\\d{3}|[2-8]\\d{4}",[5,7],[["(\\d{2})(\\d{3})","$1-$2",["[2-4]|50|6[09]|7[0-24-69]|8[05]"]],["(\\d{4})(\\d{3})","$1 $2",["0"]],["(\\d{3})(\\d{4})","$1 $2",["[5-9]"]]]],TR:["90","00","4\\d{6}|8\\d{11,12}|(?:[2-58]\\d\\d|900)\\d{7}",[7,10,12,13],[["(\\d{3})(\\d{3})(\\d{4})","$1 $2 $3",["512|8[01589]|90"],"0$1",1],["(\\d{3})(\\d{3})(\\d{2})(\\d{2})","$1 $2 $3 $4",["5"],"0$1",1],["(\\d{3})(\\d{3})(\\d{2})(\\d{2})","$1 $2 $3 $4",["[24][1-8]|3[1-9]"],"(0$1)",1],["(\\d{3})(\\d{3})(\\d{6,7})","$1 $2 $3",["80"],"0$1",1]],"0"],TT:["1","011","(?:[58]\\d\\d|900)\\d{7}",[10],0,"1",0,"([2-46-8]\\d{6})$|1","868$1",0,"868"],TV:["688","00","(?:2|7\\d\\d|90)\\d{4}",[5,6,7],[["(\\d{2})(\\d{3})","$1 $2",["2"]],["(\\d{2})(\\d{4})","$1 $2",["90"]],["(\\d{2})(\\d{5})","$1 $2",["7"]]]],TW:["886","0(?:0[25-79]|19)","(?:00801|[2-689]\\d\\d)\\d{6}|7\\d{9,10}|[2-8]\\d{7}|2\\d{6}",[7,8,9,10,11],[["(\\d{2})(\\d)(\\d{4})","$1 $2 $3",["202"],"0$1"],["(\\d{3})(\\d{5})","$1 $2",["826"],"0$1"],["(\\d{3})(\\d{2})(\\d{3})","$1 $2 $3",["83"],"0$1"],["(\\d{2})(\\d{2})(\\d{4})","$1 $2 $3",["82"],"0$1"],["(\\d{2})(\\d{3})(\\d{3,4})","$1 $2 $3",["[25]0|37|49|8[09]"],"0$1"],["(\\d)(\\d{3,4})(\\d{4})","$1 $2 $3",["[23568]|4(?:0[02-48]|[1-478])|7[1-9]","[23568]|4(?:0[2-48]|[1-478])|(?:400|7)[1-9]"],"0$1"],["(\\d{3})(\\d{3})(\\d{3})","$1 $2 $3",["[49]"],"0$1"],["(\\d{2})(\\d{4})(\\d{4,5})","$1 $2 $3",["7"],"0$1"]],"0",0,0,0,0,0,0,0,"#"],TZ:["255","00[056]","(?:[25-8]\\d|41|90)\\d{7}",[9],[["(\\d{3})(\\d{2})(\\d{4})","$1 $2 $3",["[89]"],"0$1"],["(\\d{2})(\\d{3})(\\d{4})","$1 $2 $3",["[24]"],"0$1"],["(\\d{2})(\\d{7})","$1 $2",["5"]],["(\\d{3})(\\d{3})(\\d{3})","$1 $2 $3",["[67]"],"0$1"]],"0"],UA:["380","00","[89]\\d{9}|[3-9]\\d{8}",[9,10],[["(\\d{3})(\\d{3})(\\d{3})","$1 $2 $3",["6[12][29]|(?:3[1-8]|4[136-8]|5[12457]|6[49])2|(?:56|65)[24]","6[12][29]|(?:35|4[1378]|5[12457]|6[49])2|(?:56|65)[24]|(?:3[1-46-8]|46)2[013-9]"],"0$1"],["(\\d{4})(\\d{5})","$1 $2",["3[1-8]|4(?:[1367]|[45][6-9]|8[4-6])|5(?:[1-5]|6[0135689]|7[4-6])|6(?:[12][3-7]|[459])","3[1-8]|4(?:[1367]|[45][6-9]|8[4-6])|5(?:[1-5]|6(?:[015689]|3[02389])|7[4-6])|6(?:[12][3-7]|[459])"],"0$1"],["(\\d{2})(\\d{3})(\\d{4})","$1 $2 $3",["[3-7]|89|9[1-9]"],"0$1"],["(\\d{3})(\\d{3})(\\d{3,4})","$1 $2 $3",["[89]"],"0$1"]],"0",0,0,0,0,0,0,"0~0"],UG:["256","00[057]","800\\d{6}|(?:[29]0|[347]\\d)\\d{7}",[9],[["(\\d{4})(\\d{5})","$1 $2",["202","2024","20240"],"0$1"],["(\\d{3})(\\d{6})","$1 $2",["20[0-35-7]|4(?:6[45]|[7-9])|[7-9]","20(?:[0135-7]|2[5-9])|4(?:6[45]|[7-9])|[7-9]"],"0$1"],["(\\d{2})(\\d{7})","$1 $2",["[2-4]"],"0$1"]],"0"],US:["1","011","[2-9]\\d{9}|3\\d{6}",[10],[["(\\d{3})(\\d{4})","$1-$2",["310"],0,1],["(\\d{3})(\\d{3})(\\d{4})","($1) $2-$3",["[2-9]"],0,1,"$1-$2-$3"]],"1",0,0,0,0,0,[["983[2-57-9]\\d{6}|(?:2(?:0[1-35-9]|1[02-9]|2[03-57-9]|3[1459]|4[08]|5[1-46]|6[0279]|7[02469]|8[13])|3(?:0[1-57-9]|1[02-9]|2[013-79]|3[0-24679]|4[167]|5[0-3]|6[01349]|8[056])|4(?:0[124-9]|1[02-579]|2[3-5]|3[0245]|4[023578]|58|6[349]|7[02589]|8[04])|5(?:0[1-57-9]|1[0235-8]|20|3[0149]|4[01]|5[179]|6[1-47]|7[0-5]|8[0256])|6(?:0[1-35-9]|1[024-9]|2[03689]|3[016]|4[0156]|5[01679]|6[0-279]|78|8[0-269])|7(?:0[1-46-8]|1[2-9]|2[04-8]|3[0-2478]|4[0378]|5[47]|6[02359]|7[0-59]|8[156])|8(?:0[1-68]|1[02-8]|2[0168]|3[0-2589]|4[03578]|5[046-9]|6[02-5]|7[028])|9(?:0[1346-9]|1[02-9]|2[0589]|3[0146-8]|4[01357-9]|5[12469]|7[0-3589]|8[04-69]))[2-9]\\d{6}"],[""],["8(?:00|33|44|55|66|77|88)[2-9]\\d{6}"],["900[2-9]\\d{6}"],["52(?:3(?:[2-46-9][02-9]\\d|5(?:[02-46-9]\\d|5[0-46-9]))|4(?:[2-478][02-9]\\d|5(?:[034]\\d|2[024-9]|5[0-46-9])|6(?:0[1-9]|[2-9]\\d)|9(?:[05-9]\\d|2[0-5]|49)))\\d{4}|52[34][2-9]1[02-9]\\d{4}|5(?:00|2[125-9]|3[23]|44|66|77|88)[2-9]\\d{6}"]]],UY:["598","0(?:0|1[3-9]\\d)","0004\\d{2,9}|[1249]\\d{7}|2\\d{3,4}|(?:[49]\\d|80)\\d{5}",[4,5,6,7,8,9,10,11,12,13],[["(\\d{4,5})","$1",["21"]],["(\\d{3})(\\d{3,4})","$1 $2",["0"]],["(\\d{3})(\\d{4})","$1 $2",["[49]0|8"],"0$1"],["(\\d{2})(\\d{3})(\\d{3})","$1 $2 $3",["9"],"0$1"],["(\\d{4})(\\d{4})","$1 $2",["[124]"]],["(\\d{3})(\\d{3})(\\d{2,4})","$1 $2 $3",["0"]],["(\\d{3})(\\d{3})(\\d{3})(\\d{2,4})","$1 $2 $3 $4",["0"]]],"0",0,0,0,0,0,0,"00"," int. "],UZ:["998","00","(?:20|33|[5-9]\\d)\\d{7}",[9],[["(\\d{2})(\\d{3})(\\d{2})(\\d{2})","$1 $2 $3 $4",["[235-9]"]]]],VA:["39","00","0\\d{5,10}|3[0-8]\\d{7,10}|55\\d{8}|8\\d{5}(?:\\d{2,4})?|(?:1\\d|39)\\d{7,8}",[6,7,8,9,10,11,12],0,0,0,0,0,0,"06698"],VC:["1","011","(?:[58]\\d\\d|784|900)\\d{7}",[10],0,"1",0,"([2-7]\\d{6})$|1","784$1",0,"784"],VE:["58","00","[68]00\\d{7}|(?:[24]\\d|[59]0)\\d{8}",[10],[["(\\d{3})(\\d{7})","$1-$2",["[24-689]"],"0$1"]],"0"],VG:["1","011","(?:284|[58]\\d\\d|900)\\d{7}",[10],0,"1",0,"([2-578]\\d{6})$|1","284$1",0,"284"],VI:["1","011","[58]\\d{9}|(?:34|90)0\\d{7}",[10],0,"1",0,"([2-9]\\d{6})$|1","340$1",0,"340"],VN:["84","00","[12]\\d{9}|[135-9]\\d{8}|[16]\\d{6,7}|7\\d{6}",[7,8,9,10],[["(\\d{4})(\\d{4,6})","$1 $2",["1(?:2[02]|[89])"],0,1],["(\\d{2})(\\d{3})(\\d{2})(\\d{2})","$1 $2 $3 $4",["1[26]|6"],"0$1",1],["(\\d{3})(\\d{3})(\\d{3})","$1 $2 $3",["[1357-9]"],"0$1",1],["(\\d{2})(\\d{4})(\\d{4})","$1 $2 $3",["2[48]"],"0$1",1],["(\\d{3})(\\d{4})(\\d{3})","$1 $2 $3",["2"],"0$1",1]],"0"],VU:["678","00","[57-9]\\d{6}|(?:[238]\\d|48)\\d{3}",[5,7],[["(\\d{3})(\\d{4})","$1 $2",["[57-9]"]]]],WF:["681","00","(?:40|72|8\\d{4})\\d{4}|[89]\\d{5}",[6,9],[["(\\d{2})(\\d{2})(\\d{2})","$1 $2 $3",["[47-9]"]],["(\\d{3})(\\d{2})(\\d{2})(\\d{2})","$1 $2 $3 $4",["8"]]]],WS:["685","0","(?:[2-6]|8\\d{5})\\d{4}|[78]\\d{6}|[68]\\d{5}",[5,6,7,10],[["(\\d{5})","$1",["[2-5]|6[1-9]"]],["(\\d{3})(\\d{3,7})","$1 $2",["[68]"]],["(\\d{2})(\\d{5})","$1 $2",["7"]]]],XK:["383","00","2\\d{7,8}|3\\d{7,11}|(?:4\\d\\d|[89]00)\\d{5}",[8,9,10,11,12],[["(\\d{3})(\\d{5})","$1 $2",["[89]"],"0$1"],["(\\d{2})(\\d{3})(\\d{3})","$1 $2 $3",["[2-4]"],"0$1"],["(\\d{3})(\\d{3})(\\d{3})","$1 $2 $3",["2|39"],"0$1"],["(\\d{2})(\\d{7,10})","$1 $2",["3"],"0$1"]],"0"],YE:["967","00","(?:1|7\\d)\\d{7}|[1-7]\\d{6}",[7,8,9],[["(\\d)(\\d{3})(\\d{3,4})","$1 $2 $3",["[1-6]|7(?:[24-6]|8[0-7])"],"0$1"],["(\\d{3})(\\d{3})(\\d{3})","$1 $2 $3",["7"],"0$1"]],"0"],YT:["262","00","(?:639\\d|7093)\\d{5}|(?:26|80|9\\d)\\d{7}",[9],0,"0",0,0,0,0,0,[["26(?:89\\d|9(?:0[0-467]|15|5[0-4]|6\\d|[78]0))\\d{4}"],["(?:639(?:0[0-79]|1[019]|[267]\\d|3[09]|40|5[05-9]|9[04-79])|7093[5-7])\\d{4}"],["80\\d{7}"],0,0,0,0,0,["9(?:(?:39|47)8[01]|769\\d)\\d{4}"]]],ZA:["27","00","[1-79]\\d{8}|8\\d{4,9}",[5,6,7,8,9,10],[["(\\d{2})(\\d{3,4})","$1 $2",["8[1-4]"],"0$1"],["(\\d{2})(\\d{3})(\\d{2,3})","$1 $2 $3",["8[1-4]"],"0$1"],["(\\d{3})(\\d{3})(\\d{3})","$1 $2 $3",["860"],"0$1"],["(\\d{2})(\\d{3})(\\d{4})","$1 $2 $3",["[1-9]"],"0$1"],["(\\d{3})(\\d{3})(\\d{4})","$1 $2 $3",["8"],"0$1"]],"0"],ZM:["260","00","800\\d{6}|(?:21|[579]\\d|63)\\d{7}",[9],[["(\\d{3})(\\d{3})(\\d{3})","$1 $2 $3",["[28]"],"0$1"],["(\\d{2})(\\d{7})","$1 $2",["[579]"],"0$1"]],"0"],ZW:["263","00","8\\d{6}(?:\\d{3})?|[235-8]\\d{8}",[7,9,10],[["(\\d{3})(\\d{4})","$1 $2",["80"],"0$1"],["(\\d{2})(\\d{3})(\\d{3,4})","$1 $2 $3",["29[013-9]"],"0$1"],["(\\d{2})(\\d{7})","$1 $2",["[256]|39|8[13-59]"],"(0$1)"],["(\\d{2})(\\d{3})(\\d{4})","$1 $2 $3",["7"],"0$1"],["(\\d{3})(\\d{3})(\\d{3,4})","$1 $2 $3",["3"],"0$1"],["(\\d{4})(\\d{6})","$1 $2",["8"],"0$1"]],"0"]},nonGeographic:{800:["800",0,"(?:00|[1-9]\\d)\\d{6}",[8],[["(\\d{4})(\\d{4})","$1 $2",["\\d"]]],0,0,0,0,0,0,[0,0,["(?:00|[1-9]\\d)\\d{6}"]]],808:["808",0,"[1-9]\\d{7}",[8],[["(\\d{4})(\\d{4})","$1 $2",["[1-9]"]]],0,0,0,0,0,0,[0,0,0,0,0,0,0,0,0,["[1-9]\\d{7}"]]],870:["870",0,"7\\d{11}|[235-7]\\d{8}",[9,12],[["(\\d{3})(\\d{3})(\\d{3})","$1 $2 $3",["[235-7]"]]],0,0,0,0,0,0,[0,["(?:[356]|774[45])\\d{8}|7[6-8]\\d{7}"],0,0,0,0,0,0,["2\\d{8}",[9]]]],878:["878",0,"10\\d{10}",[12],[["(\\d{2})(\\d{5})(\\d{5})","$1 $2 $3",["1"]]],0,0,0,0,0,0,[0,0,0,0,0,0,0,0,["10\\d{10}"]]],881:["881",0,"6\\d{9}|[0-36-9]\\d{8}",[9,10],[["(\\d)(\\d{3})(\\d{5})","$1 $2 $3",["[0-37-9]"]],["(\\d)(\\d{3})(\\d{5,6})","$1 $2 $3",["6"]]],0,0,0,0,0,0,[0,["6\\d{9}|[0-36-9]\\d{8}"]]],882:["882",0,"[13]\\d{6}(?:\\d{2,5})?|[19]\\d{7}|(?:[25]\\d\\d|4)\\d{7}(?:\\d{2})?",[7,8,9,10,11,12],[["(\\d{2})(\\d{5})","$1 $2",["16|342"]],["(\\d{2})(\\d{6})","$1 $2",["49"]],["(\\d{2})(\\d{2})(\\d{4})","$1 $2 $3",["1[36]|9"]],["(\\d{2})(\\d{4})(\\d{3})","$1 $2 $3",["3[23]"]],["(\\d{2})(\\d{3,4})(\\d{4})","$1 $2 $3",["16"]],["(\\d{2})(\\d{4})(\\d{4})","$1 $2 $3",["10|23|3(?:[15]|4[57])|4|5[12]"]],["(\\d{3})(\\d{4})(\\d{4})","$1 $2 $3",["34"]],["(\\d{2})(\\d{4,5})(\\d{5})","$1 $2 $3",["[1-35]"]]],0,0,0,0,0,0,[0,["342\\d{4}|(?:337|49)\\d{6}|(?:3(?:2|47|7\\d{3})|5(?:0\\d{3}|2[0-2]))\\d{7}",[7,8,9,10,12]],0,0,0,["348[57]\\d{7}",[11]],0,0,["1(?:3(?:0[0347]|[13][0139]|2[035]|4[013568]|6[0459]|7[06]|8[15-8]|9[0689])\\d{4}|6\\d{5,10})|(?:345\\d|9[89])\\d{6}|(?:10|2(?:3|85\\d)|3(?:[15]|[69]\\d\\d)|4[15-8]|51)\\d{8}"]]],883:["883",0,"(?:[1-4]\\d|51)\\d{6,10}",[8,9,10,11,12],[["(\\d{3})(\\d{3})(\\d{2,8})","$1 $2 $3",["[14]|2[24-689]|3[02-689]|51[24-9]"]],["(\\d{3})(\\d{3})(\\d{3})","$1 $2 $3",["510"]],["(\\d{3})(\\d{3})(\\d{4})","$1 $2 $3",["21"]],["(\\d{4})(\\d{4})(\\d{4})","$1 $2 $3",["51[13]"]],["(\\d{3})(\\d{3})(\\d{3})(\\d{3})","$1 $2 $3 $4",["[235]"]]],0,0,0,0,0,0,[0,0,0,0,0,0,0,0,["(?:2(?:00\\d\\d|10)|(?:370[1-9]|51\\d0)\\d)\\d{7}|51(?:00\\d{5}|[24-9]0\\d{4,7})|(?:1[0-79]|2[24-689]|3[02-689]|4[0-4])0\\d{5,9}"]]],888:["888",0,"\\d{11}",[11],[["(\\d{3})(\\d{3})(\\d{5})","$1 $2 $3"]],0,0,0,0,0,0,[0,0,0,0,0,0,["\\d{11}"]]],979:["979",0,"[1359]\\d{8}",[9],[["(\\d)(\\d{4})(\\d{4})","$1 $2 $3",["[1359]"]]],0,0,0,0,0,0,[0,0,0,["[1359]\\d{8}"]]]}};function n(t,n){var r=Array.prototype.slice.call(n);return r.push(e),t.apply(this,r)}function r(t,e){t=t.split("-"),e=e.split("-");for(var n=t[0].split("."),r=e[0].split("."),d=0;d<3;d++){var i=Number(n[d]),o=Number(r[d]);if(i>o)return 1;if(o>i)return-1;if(!isNaN(i)&&isNaN(o))return 1;if(isNaN(i)&&!isNaN(o))return-1}return t[1]&&e[1]?t[1]>e[1]?1:t[1]<e[1]?-1:0:!t[1]&&e[1]?1:t[1]&&!e[1]?-1:0}var d={}.constructor;function i(t){return null!=t&&t.constructor===d}var o=/^\d+$/;function a(t){return a="function"==typeof Symbol&&"symbol"==typeof Symbol.iterator?function(t){return typeof t}:function(t){return t&&"function"==typeof Symbol&&t.constructor===Symbol&&t!==Symbol.prototype?"symbol":typeof t},a(t)}function u(t,e){if(!(t instanceof e))throw new TypeError("Cannot call a class as a function")}function $(t,e,n){return e&&function(t,e){for(var n=0;n<e.length;n++){var r=e[n];r.enumerable=r.enumerable||!1,r.configurable=!0,"value"in r&&(r.writable=!0),Object.defineProperty(t,l(r.key),r)}}(t.prototype,e),Object.defineProperty(t,"prototype",{writable:!1}),t}function l(t){var e=function(t,e){if("object"!=a(t)||!t)return t;var n=t[Symbol.toPrimitive];if(void 0!==n){var r=n.call(t,e);if("object"!=a(r))return r;throw new TypeError("@@toPrimitive must return a primitive value.")}return String(t)}(t,"string");return"symbol"==a(e)?e:e+""}var c=" ext. ",s=function(){return $(function t(e){u(this,t),p(e),this.metadata=e,P.call(this,e)},[{key:"getCountries",value:function(){return Object.keys(this.metadata.countries).filter(function(t){return"001"!==t})}},{key:"getCountryMetadata",value:function(t){return this.metadata.countries[t]}},{key:"nonGeographic",value:function(){if(!(this.v1||this.v2||this.v3))return this.metadata.nonGeographic||this.metadata.nonGeographical}},{key:"hasCountry",value:function(t){return void 0!==this.getCountryMetadata(t)}},{key:"hasCallingCode",value:function(t){if(this.getCountryCodesForCallingCode(t))return!0;if(this.nonGeographic()){if(this.nonGeographic()[t])return!0}else{var e=this.countryCallingCodes()[t];if(e&&1===e.length&&"001"===e[0])return!0}}},{key:"isNonGeographicCallingCode",value:function(t){return this.nonGeographic()?!!this.nonGeographic()[t]:!this.getCountryCodesForCallingCode(t)}},{key:"country",value:function(t){return this.selectNumberingPlan(t)}},{key:"selectNumberingPlan",value:function(t,e){var n,r,d;if(t&&(d=t,o.test(d)?r=t:n=t),e&&(r=e),n&&"001"!==n){var i=this.getCountryMetadata(n);if(!i)throw new Error("Unknown country: ".concat(n));this.numberingPlan=new f(i,this)}else if(r){if(!this.hasCallingCode(r))throw new Error("Unknown calling code: ".concat(r));this.numberingPlan=new f(this.getNumberingPlanMetadata(r),this)}else this.numberingPlan=void 0;return this}},{key:"getCountryCodesForCallingCode",value:function(t){var e=this.countryCallingCodes()[t];if(e){if(1===e.length&&3===e[0].length)return;return e}}},{key:"getCountryCodeForCallingCode",value:function(t){var e=this.getCountryCodesForCallingCode(t);if(e)return e[0]}},{key:"getNumberingPlanMetadata",value:function(t){var e=this.getCountryCodeForCallingCode(t);if(e)return this.getCountryMetadata(e);if(this.nonGeographic()){var n=this.nonGeographic()[t];if(n)return n}else{var r=this.countryCallingCodes()[t];if(r&&1===r.length&&"001"===r[0])return this.metadata.countries["001"]}}},{key:"countryCallingCode",value:function(){return this.numberingPlan.callingCode()}},{key:"IDDPrefix",value:function(){return this.numberingPlan.IDDPrefix()}},{key:"defaultIDDPrefix",value:function(){return this.numberingPlan.defaultIDDPrefix()}},{key:"nationalNumberPattern",value:function(){return this.numberingPlan.nationalNumberPattern()}},{key:"possibleLengths",value:function(){return this.numberingPlan.possibleLengths()}},{key:"formats",value:function(){return this.numberingPlan.formats()}},{key:"nationalPrefixForParsing",value:function(){return this.numberingPlan.nationalPrefixForParsing()}},{key:"nationalPrefixTransformRule",value:function(){return this.numberingPlan.nationalPrefixTransformRule()}},{key:"leadingDigits",value:function(){return this.numberingPlan.leadingDigits()}},{key:"hasTypes",value:function(){return this.numberingPlan.hasTypes()}},{key:"type",value:function(t){return this.numberingPlan.type(t)}},{key:"ext",value:function(){return this.numberingPlan.ext()}},{key:"countryCallingCodes",value:function(){return this.v1?this.metadata.country_phone_code_to_countries:this.metadata.country_calling_codes}},{key:"chooseCountryByCountryCallingCode",value:function(t){return this.selectNumberingPlan(t)}},{key:"hasSelectedNumberingPlan",value:function(){return void 0!==this.numberingPlan}}])}(),f=function(){return $(function t(e,n){u(this,t),this.globalMetadataObject=n,this.metadata=e,P.call(this,n.metadata)},[{key:"callingCode",value:function(){return this.metadata[0]}},{key:"_getDefaultCountryMetadataForThisCallingCode",value:function(){return this.globalMetadataObject.getNumberingPlanMetadata(this.callingCode())}},{key:"getDefaultCountryMetadataForRegion",value:function(){return this._getDefaultCountryMetadataForThisCallingCode()}},{key:"IDDPrefix",value:function(){if(!this.v1&&!this.v2)return this.metadata[1]}},{key:"defaultIDDPrefix",value:function(){if(!this.v1&&!this.v2)return this.metadata[12]}},{key:"nationalNumberPattern",value:function(){return this.v1||this.v2?this.metadata[1]:this.metadata[2]}},{key:"possibleLengths",value:function(){if(!this.v1)return this.metadata[this.v2?2:3]}},{key:"_getFormats",value:function(t){return t[this.v1?2:this.v2?3:4]}},{key:"formats",value:function(){var t=this,e=this._getFormats(this.metadata)||this._getFormats(this._getDefaultCountryMetadataForThisCallingCode())||[];return e.map(function(e){return new h(e,t)})}},{key:"nationalPrefix",value:function(){return this.metadata[this.v1?3:this.v2?4:5]}},{key:"_getNationalPrefixFormattingRule",value:function(t){return t[this.v1?4:this.v2?5:6]}},{key:"nationalPrefixFormattingRule",value:function(){return this._getNationalPrefixFormattingRule(this.metadata)||this._getNationalPrefixFormattingRule(this._getDefaultCountryMetadataForThisCallingCode())}},{key:"_nationalPrefixForParsing",value:function(){return this.metadata[this.v1?5:this.v2?6:7]}},{key:"nationalPrefixForParsing",value:function(){return this._nationalPrefixForParsing()||this.nationalPrefix()}},{key:"nationalPrefixTransformRule",value:function(){return this.metadata[this.v1?6:this.v2?7:8]}},{key:"_getNationalPrefixIsOptionalWhenFormatting",value:function(){return!!this.metadata[this.v1?7:this.v2?8:9]}},{key:"nationalPrefixIsOptionalWhenFormattingInNationalFormat",value:function(){return this._getNationalPrefixIsOptionalWhenFormatting(this.metadata)||this._getNationalPrefixIsOptionalWhenFormatting(this._getDefaultCountryMetadataForThisCallingCode())}},{key:"leadingDigits",value:function(){return this.metadata[this.v1?8:this.v2?9:10]}},{key:"types",value:function(){return this.metadata[this.v1?9:this.v2?10:11]}},{key:"hasTypes",value:function(){return(!this.types()||0!==this.types().length)&&!!this.types()}},{key:"type",value:function(t){if(this.hasTypes()&&g(this.types(),t))return new m(g(this.types(),t),this)}},{key:"ext",value:function(){return this.v1||this.v2?c:this.metadata[13]||c}}])}(),h=function(){return $(function t(e,n){u(this,t),this._format=e,this.metadata=n},[{key:"pattern",value:function(){return this._format[0]}},{key:"format",value:function(){return this._format[1]}},{key:"leadingDigitsPatterns",value:function(){return this._format[2]||[]}},{key:"nationalPrefixFormattingRule",value:function(){return this._format[3]||this.metadata.nationalPrefixFormattingRule()}},{key:"nationalPrefixIsOptionalWhenFormattingInNationalFormat",value:function(){return!!this._format[4]||this.metadata.nationalPrefixIsOptionalWhenFormattingInNationalFormat()}},{key:"nationalPrefixIsMandatoryWhenFormattingInNationalFormat",value:function(){return this.usesNationalPrefix()&&!this.nationalPrefixIsOptionalWhenFormattingInNationalFormat()}},{key:"usesNationalPrefix",value:function(){return!(!this.nationalPrefixFormattingRule()||y.test(this.nationalPrefixFormattingRule()))}},{key:"internationalFormat",value:function(){return this._format[5]||this.format()}}])}(),y=/^\(?\$1\)?$/,m=function(){return $(function t(e,n){u(this,t),this.type=e,this.metadata=n},[{key:"pattern",value:function(){return this.metadata.v1?this.type:this.type[0]}},{key:"possibleLengths",value:function(){if(!this.metadata.v1)return this.type[1]||this.metadata.possibleLengths()}}])}();function g(t,e){switch(e){case"FIXED_LINE":return t[0];case"MOBILE":return t[1];case"TOLL_FREE":return t[2];case"PREMIUM_RATE":return t[3];case"PERSONAL_NUMBER":return t[4];case"VOICEMAIL":return t[5];case"UAN":return t[6];case"PAGER":return t[7];case"VOIP":return t[8];case"SHARED_COST":return t[9]}}function p(t){if(!t)throw new Error("[libphonenumber-js] `metadata` argument not passed. Check your arguments.");if(!i(t)||!i(t.countries))throw new Error("[libphonenumber-js] `metadata` argument was passed but it's not a valid metadata. Must be an object having `.countries` child object property. Got ".concat(i(t)?"an object of shape: { "+Object.keys(t).join(", ")+" }":"a "+b(t)+": "+t,"."))}var b=function(t){return a(t)};function v(t,e){var n=new s(e);return n.hasCountry(t)?n.selectNumberingPlan(t).ext():c}function C(t,e){var n=new s(e);if(n.hasCountry(t))return n.selectNumberingPlan(t).countryCallingCode();throw new Error("Unknown country: ".concat(t))}function N(t,e){return e.countries.hasOwnProperty(t)}function P(t){var e=t.version;"number"==typeof e?(this.v1=1===e,this.v2=2===e,this.v3=3===e,this.v4=4===e):e?-1===r(e,"1.2.0")?this.v2=!0:-1===r(e,"1.7.35")?this.v3=!0:this.v4=!0:this.v1=!0}function S(t,e,n){return function(t,e,n,r){n&&(r=new s(r.metadata)).selectNumberingPlan(n);var d=r.type(e),i=d&&d.possibleLengths()||r.possibleLengths();if(!i)return"IS_POSSIBLE";var o=t.length,a=i[0];if(a===o)return"IS_POSSIBLE";if(a>o)return"TOO_SHORT";if(i[i.length-1]<o)return"TOO_LONG";return i.indexOf(o,1)>=0?"IS_POSSIBLE":"INVALID_LENGTH"}(t,void 0,e,n)}function w(t,e){return"IS_POSSIBLE"===S(t,void 0,e)}function x(t,e){return t=t||"",new RegExp("^(?:"+e+")$").test(t)}function O(t,e){var n="undefined"!=typeof Symbol&&t[Symbol.iterator]||t["@@iterator"];if(n)return(n=n.call(t)).next.bind(n);if(Array.isArray(t)||(n=function(t,e){if(t){if("string"==typeof t)return E(t,e);var n={}.toString.call(t).slice(8,-1);return"Object"===n&&t.constructor&&(n=t.constructor.name),"Map"===n||"Set"===n?Array.from(t):"Arguments"===n||/^(?:Ui|I)nt(?:8|16|32)(?:Clamped)?Array$/.test(n)?E(t,e):void 0}}(t))||e){n&&(t=n);var r=0;return function(){return r>=t.length?{done:!0}:{done:!1,value:t[r++]}}}throw new TypeError("Invalid attempt to iterate non-iterable instance.\nIn order to be iterable, non-array objects must have a [Symbol.iterator]() method.")}function E(t,e){(null==e||e>t.length)&&(e=t.length);for(var n=0,r=Array(e);n<e;n++)r[n]=t[n];return r}var I=["MOBILE","PREMIUM_RATE","TOLL_FREE","SHARED_COST","VOIP","PERSONAL_NUMBER","PAGER","UAN","VOICEMAIL"];function T(t,e,n){if(e=e||{},t.country||t.countryCallingCode){var r=new s(n);r.selectNumberingPlan(t.country||t.countryCallingCode);var d=e.v2?t.nationalNumber:t.phone;if(x(d,r.nationalNumberPattern())){if(A(d,"FIXED_LINE",r))return r.type("MOBILE")&&""===r.type("MOBILE").pattern()?"FIXED_LINE_OR_MOBILE":r.type("MOBILE")?A(d,"MOBILE",r)?"FIXED_LINE_OR_MOBILE":"FIXED_LINE":"FIXED_LINE_OR_MOBILE";for(var i,o=O(I);!(i=o()).done;){var a=i.value;if(A(d,a,r))return a}}}}function A(t,e,n){var r=n.type(e);return!(!r||!r.pattern())&&(!(r.possibleLengths()&&r.possibleLengths().indexOf(t.length)<0)&&x(t,r.pattern()))}var j=/^[A-Z]{2}$/;function F(t,e){var n,r,d,i=new s(e);return d=t,j.test(d)?(n=t,i.selectNumberingPlan(n),r=i.countryCallingCode()):r=t,{country:n,callingCode:r}}function k(t,e,n){var r=new s(n).getCountryCodesForCallingCode(t);return r?r.filter(function(t){return function(t,e,n){var r=new s(n);return r.selectNumberingPlan(e),r.numberingPlan.possibleLengths().indexOf(t.length)>=0}(e,t,n)}):[]}var M="0-9０-９٠-٩۰-۹",R="".concat("-‐-―−ー－").concat("／/").concat("．.").concat("  ­​⁠　").concat("()（）［］\\[\\]").concat("~⁓∼～"),D="+＋",_=new RegExp("(["+M+"])");function L(t,e,n,r){if(e){var d=new s(r);d.selectNumberingPlan(e||n);var i=new RegExp(d.IDDPrefix());if(0===t.search(i)){var o=(t=t.slice(t.match(i)[0].length)).match(_);if(!(o&&null!=o[1]&&o[1].length>0&&"0"===o[1]))return t}}}function G(t,e){if(t&&e.numberingPlan.nationalPrefixForParsing()){var n=new RegExp("^(?:"+e.numberingPlan.nationalPrefixForParsing()+")"),r=n.exec(t);if(r){var d,i,o,a=r.length-1,u=a>0&&r[a];if(e.nationalPrefixTransformRule()&&u)d=t.replace(n,e.nationalPrefixTransformRule()),a>1&&(i=r[1]);else{var $=r[0];d=t.slice($.length),u&&(i=r[1])}if(u){var l=t.indexOf(r[1]);t.slice(0,l)===e.numberingPlan.nationalPrefix()&&(o=e.numberingPlan.nationalPrefix())}else o=r[0];return{nationalNumber:d,nationalPrefix:o,carrierCode:i}}}return{nationalNumber:t}}function B(t,e){var n="undefined"!=typeof Symbol&&t[Symbol.iterator]||t["@@iterator"];if(n)return(n=n.call(t)).next.bind(n);if(Array.isArray(t)||(n=function(t,e){if(t){if("string"==typeof t)return U(t,e);var n={}.toString.call(t).slice(8,-1);return"Object"===n&&t.constructor&&(n=t.constructor.name),"Map"===n||"Set"===n?Array.from(t):"Arguments"===n||/^(?:Ui|I)nt(?:8|16|32)(?:Clamped)?Array$/.test(n)?U(t,e):void 0}}(t))||e){n&&(t=n);var r=0;return function(){return r>=t.length?{done:!0}:{done:!1,value:t[r++]}}}throw new TypeError("Invalid attempt to iterate non-iterable instance.\nIn order to be iterable, non-array objects must have a [Symbol.iterator]() method.")}function U(t,e){(null==e||e>t.length)&&(e=t.length);for(var n=0,r=Array(e);n<e;n++)r[n]=t[n];return r}function H(t,e,n){for(var r,d=new s(n),i=B(e);!(r=i()).done;){var o=r.value;if(d.selectNumberingPlan(o),d.leadingDigits()){if(t&&0===t.search(d.leadingDigits()))return o}else if(T({phone:t,country:o},void 0,d.metadata))return o}}function W(t,e){var n=e.nationalNumber,r=e.metadata,d=r.getCountryCodesForCallingCode(t);if(d)return 1===d.length?d[0]:H(n,d,r.metadata)}function V(t,e,n){var r=G(t,n),d=r.carrierCode,i=r.nationalNumber;if(i!==t){if(!function(t,e,n){if(x(t,n.nationalNumberPattern())&&!x(e,n.nationalNumberPattern()))return!1;return!0}(t,i,n))return{nationalNumber:t};if(n.numberingPlan.possibleLengths()&&(e||(e=W(n.numberingPlan.callingCode(),{nationalNumber:i,metadata:n})),!function(t,e,n){switch(S(t,e,n)){case"TOO_SHORT":case"INVALID_LENGTH":return!1;default:return!0}}(i,e,n)))return{nationalNumber:t}}return{nationalNumber:i,carrierCode:d}}function K(t,e,n,r,d){if(!(e||n||r))return{number:t};var i=e||n?C(e||n,d):r;if(0===t.indexOf(i)){var o=new s(d);o.selectNumberingPlan(e||n||r);var a=t.slice(i.length),u=V(a,void 0,o).nationalNumber,$=V(t,void 0,o).nationalNumber;if(!x($,o.nationalNumberPattern())&&x(u,o.nationalNumberPattern())||"TOO_LONG"===S($,void 0,o))return{countryCallingCode:i,number:a}}return{number:t}}function Y(t,e,n,r,d){if(!t)return{};var i;if("+"!==t[0]){var o=L(t,e||n,r,d);if(!o||o===t){if(e||n||r){var a=K(t,e,n,r,d),u=a.countryCallingCode,$=a.number;if(u)return{countryCallingCodeSource:"FROM_NUMBER_WITHOUT_PLUS_SIGN",countryCallingCode:u,number:$}}return{number:t}}i=!0,t="+"+o}if("0"===t[1])return{};for(var l=new s(d),c=2;c-1<=3&&c<=t.length;){var f=t.slice(1,c);if(l.hasCallingCode(f))return l.selectNumberingPlan(f),{countryCallingCodeSource:i?"FROM_NUMBER_WITH_IDD":"FROM_NUMBER_WITH_PLUS_SIGN",countryCallingCode:f,number:t.slice(c)};c++}return{}}function Z(t){return t.replace(new RegExp("[".concat(R,"]+"),"g")," ").trim()}var X=/(\$\d)/;function J(t,e,n){var r=n.useInternationalFormat,d=n.withNationalPrefix;n.carrierCode,n.metadata;var i=t.replace(new RegExp(e.pattern()),r?e.internationalFormat():d&&e.nationalPrefixFormattingRule()?e.format().replace(X,e.nationalPrefixFormattingRule()):e.format());return r?Z(i):i}var Q=/^[\d]+(?:[~\u2053\u223C\uFF5E][\d]+)?$/;var z=function(t){return"([".concat(M,"]{1,").concat(t,"})")};function q(t){var e="[  \\t,]*",n="[:\\.．]?[  \\t,-]*",r="#?",d="[  \\t]*";return";ext="+z("20")+"|"+(e+"(?:e?xt(?:ensi(?:ó?|ó))?n?|ｅ?ｘｔｎ?|доб|anexo)"+n+z("20")+r)+"|"+(e+"(?:[xｘ#＃~～]|int|ｉｎｔ)"+n+z("9")+r)+"|"+("[- ]+"+z("6")+"#")+"|"+(d+"(?:,{2}|;)"+n+z("15")+r)+"|"+(d+"(?:,)+"+n+z("9")+r)}var tt="["+M+"]{2}",et="[+＋]{0,1}(?:["+R+"]*["+M+"]){3,}["+R+M+"]*",nt=new RegExp("^[+＋]{0,1}(?:["+R+"]*["+M+"]){1,2}$","i"),rt=et+"(?:"+q()+")?",dt=new RegExp("^"+tt+"$|^"+rt+"$","i");function it(t){return t.length>=2&&dt.test(t)}function ot(t,e){return function(t){if(Array.isArray(t))return t}(t)||function(t,e){var n=null==t?null:"undefined"!=typeof Symbol&&t[Symbol.iterator]||t["@@iterator"];if(null!=n){var r,d,i,o,a=[],u=!0,$=!1;try{if(i=(n=n.call(t)).next,0===e);else for(;!(u=(r=i.call(n)).done)&&(a.push(r.value),a.length!==e);u=!0);}catch(t){$=!0,d=t}finally{try{if(!u&&null!=n.return&&(o=n.return(),Object(o)!==o))return}finally{if($)throw d}}return a}}(t,e)||at(t,e)||function(){throw new TypeError("Invalid attempt to destructure non-iterable instance.\nIn order to be iterable, non-array objects must have a [Symbol.iterator]() method.")}()}function at(t,e){if(t){if("string"==typeof t)return ut(t,e);var n={}.toString.call(t).slice(8,-1);return"Object"===n&&t.constructor&&(n=t.constructor.name),"Map"===n||"Set"===n?Array.from(t):"Arguments"===n||/^(?:Ui|I)nt(?:8|16|32)(?:Clamped)?Array$/.test(n)?ut(t,e):void 0}}function ut(t,e){(null==e||e>t.length)&&(e=t.length);for(var n=0,r=Array(e);n<e;n++)r[n]=t[n];return r}function $t(t){var e=t.number,n=t.ext;if(!e)return"";if("+"!==e[0])throw new Error('"formatRFC3966()" expects "number" to be in E.164 format.');return"tel:".concat(e).concat(n?";ext="+n:"")}var lt={formatExtension:function(t,e,n){return"".concat(t).concat(n.ext()).concat(e)}};function ct(t,e,n,r){n=n?function(){for(var t=1,e=arguments.length,n=new Array(e),r=0;r<e;r++)n[r]=arguments[r];for(;t<n.length;){if(n[t])for(var d in n[t])n[0][d]=n[t][d];t++}return n[0]}({},lt,n):lt;var d=new s(r);if(t.country&&"001"!==t.country){if(!d.hasCountry(t.country))throw new Error("Unknown country: ".concat(t.country));d.selectNumberingPlan(t.country)}else{if(!t.countryCallingCode)return t.phone||"";d.selectNumberingPlan(t.countryCallingCode)}var i,o=d.countryCallingCode(),a=n.v2?t.nationalNumber:t.phone;switch(e){case"NATIONAL":return a?ht(i=st(a,t.carrierCode,"NATIONAL",d,n),t.ext,d,n.formatExtension):"";case"INTERNATIONAL":return a?(i=st(a,null,"INTERNATIONAL",d,n),ht(i="+".concat(o," ").concat(i),t.ext,d,n.formatExtension)):"+".concat(o);case"E.164":return"+".concat(o).concat(a);case"RFC3966":return $t({number:"+".concat(o).concat(a),ext:t.ext});case"IDD":if(!n.fromCountry)return;var u=function(t,e,n,r,d){var i=C(r,d.metadata);if(i===n){var o=st(t,e,"NATIONAL",d);return"1"===n?n+" "+o:o}var a=function(t,e,n){var r=new s(n);return r.selectNumberingPlan(t||e),r.defaultIDDPrefix()?r.defaultIDDPrefix():Q.test(r.IDDPrefix())?r.IDDPrefix():void 0}(r,void 0,d.metadata);if(a)return"".concat(a," ").concat(n," ").concat(st(t,null,"INTERNATIONAL",d))}(a,t.carrierCode,o,n.fromCountry,d);if(!u)return;return ht(u,t.ext,d,n.formatExtension);default:throw new Error('Unknown "format" argument passed to "formatNumber()": "'.concat(e,'"'))}}function st(t,e,n,r,d){var i=ft(r.formats(),t);return i?J(t,i,{useInternationalFormat:"INTERNATIONAL"===n,withNationalPrefix:!i.nationalPrefixIsOptionalWhenFormattingInNationalFormat()||!d||!1!==d.nationalPrefix,carrierCode:e,metadata:r}):t}function ft(t,e){return function(t,e){var n=0;for(;n<t.length;){if(e(t[n]))return t[n];n++}}(t,function(t){if(t.leadingDigitsPatterns().length>0){var n=t.leadingDigitsPatterns()[t.leadingDigitsPatterns().length-1];if(0!==e.search(n))return!1}return x(e,t.pattern())})}function ht(t,e,n,r){return e?r(t,e,n):t}function yt(t){return yt="function"==typeof Symbol&&"symbol"==typeof Symbol.iterator?function(t){return typeof t}:function(t){return t&&"function"==typeof Symbol&&t.constructor===Symbol&&t!==Symbol.prototype?"symbol":typeof t},yt(t)}function mt(t,e){var n=Object.keys(t);if(Object.getOwnPropertySymbols){var r=Object.getOwnPropertySymbols(t);e&&(r=r.filter(function(e){return Object.getOwnPropertyDescriptor(t,e).enumerable})),n.push.apply(n,r)}return n}function gt(t){for(var e=1;e<arguments.length;e++){var n=null!=arguments[e]?arguments[e]:{};e%2?mt(Object(n),!0).forEach(function(e){pt(t,e,n[e])}):Object.getOwnPropertyDescriptors?Object.defineProperties(t,Object.getOwnPropertyDescriptors(n)):mt(Object(n)).forEach(function(e){Object.defineProperty(t,e,Object.getOwnPropertyDescriptor(n,e))})}return t}function pt(t,e,n){return(e=vt(e))in t?Object.defineProperty(t,e,{value:n,enumerable:!0,configurable:!0,writable:!0}):t[e]=n,t}function bt(t,e,n){return e&&function(t,e){for(var n=0;n<e.length;n++){var r=e[n];r.enumerable=r.enumerable||!1,r.configurable=!0,"value"in r&&(r.writable=!0),Object.defineProperty(t,vt(r.key),r)}}(t.prototype,e),Object.defineProperty(t,"prototype",{writable:!1}),t}function vt(t){var e=function(t,e){if("object"!=yt(t)||!t)return t;var n=t[Symbol.toPrimitive];if(void 0!==n){var r=n.call(t,e);if("object"!=yt(r))return r;throw new TypeError("@@toPrimitive must return a primitive value.")}return String(t)}(t,"string");return"symbol"==yt(e)?e:e+""}var Ct=function(){return bt(function t(e,n,r){if(function(t,e){if(!(t instanceof e))throw new TypeError("Cannot call a class as a function")}(this,t),!e)throw new TypeError("First argument is required");if("string"!=typeof e)throw new TypeError("First argument must be a string");if("+"===e[0]&&!n)throw new TypeError("`metadata` argument not passed");if(i(n)&&i(n.countries)){r=n;var d=e;if(!Nt.test(d))throw new Error('Invalid `number` argument passed: must consist of a "+" followed by digits');var o=Y(d,void 0,void 0,void 0,r);if(e=o.countryCallingCode,!(n=o.number))throw new Error("Invalid `number` argument passed: too short")}if(!n)throw new TypeError("`nationalNumber` argument is required");if("string"!=typeof n)throw new TypeError("`nationalNumber` argument must be a string");p(r);var a=F(e,r),u=a.country,$=a.callingCode;this.country=u,this.countryCallingCode=$,this.nationalNumber=n,this.number="+"+this.countryCallingCode+this.nationalNumber,this.getMetadata=function(){return r}},[{key:"setExt",value:function(t){this.ext=t}},{key:"getPossibleCountries",value:function(){return this.country?[this.country]:k(this.countryCallingCode,this.nationalNumber,this.getMetadata())}},{key:"isPossible",value:function(){return function(t,e,n){void 0===e&&(e={});var r=new s(n);if(e.v2){if(!t.countryCallingCode)throw new Error("Invalid phone number object passed");r.selectNumberingPlan(t.country||t.countryCallingCode)}else{if(!t.phone)return!1;if(t.country){if(!r.hasCountry(t.country))throw new Error("Unknown country: ".concat(t.country));r.selectNumberingPlan(t.country)}else{if(!t.countryCallingCode)throw new Error("Invalid phone number object passed");r.selectNumberingPlan(t.countryCallingCode)}}if(r.possibleLengths())return w(t.phone||t.nationalNumber,r);if(t.countryCallingCode&&r.isNonGeographicCallingCode(t.countryCallingCode))return!0;throw new Error('Missing "possibleLengths" in metadata. Perhaps the metadata has been generated before v1.0.18.')}(this,{v2:!0},this.getMetadata())}},{key:"isValid",value:function(){return function(t,e,n){e=e||{};var r=new s(n);return r.selectNumberingPlan(t.country||t.countryCallingCode),r.hasTypes()?void 0!==T(t,e,r.metadata):x(e.v2?t.nationalNumber:t.phone,r.nationalNumberPattern())}(this,{v2:!0},this.getMetadata())}},{key:"isNonGeographic",value:function(){return new s(this.getMetadata()).isNonGeographicCallingCode(this.countryCallingCode)}},{key:"isEqual",value:function(t){return this.number===t.number&&this.ext===t.ext}},{key:"getType",value:function(){return T(this,{v2:!0},this.getMetadata())}},{key:"format",value:function(t,e){return ct(this,t,e?gt(gt({},e),{},{v2:!0}):{v2:!0},this.getMetadata())}},{key:"formatNational",value:function(t){return this.format("NATIONAL",t)}},{key:"formatInternational",value:function(t){return this.format("INTERNATIONAL",t)}},{key:"getURI",value:function(t){return this.format("RFC3966",t)}}])}(),Nt=/^\+\d+$/;function Pt(t){return Pt="function"==typeof Symbol&&"symbol"==typeof Symbol.iterator?function(t){return typeof t}:function(t){return t&&"function"==typeof Symbol&&t.constructor===Symbol&&t!==Symbol.prototype?"symbol":typeof t},Pt(t)}function St(t,e,n){return e=Et(e),function(t,e){if(e&&("object"==Pt(e)||"function"==typeof e))return e;if(void 0!==e)throw new TypeError("Derived constructors may only return object or undefined");return function(t){if(void 0===t)throw new ReferenceError("this hasn't been initialised - super() hasn't been called");return t}(t)}(t,xt()?Reflect.construct(e,n||[],Et(t).constructor):e.apply(t,n))}function wt(t){var e="function"==typeof Map?new Map:void 0;return wt=function(t){if(null===t||!function(t){try{return-1!==Function.toString.call(t).indexOf("[native code]")}catch(e){return"function"==typeof t}}(t))return t;if("function"!=typeof t)throw new TypeError("Super expression must either be null or a function");if(void 0!==e){if(e.has(t))return e.get(t);e.set(t,n)}function n(){return function(t,e,n){if(xt())return Reflect.construct.apply(null,arguments);var r=[null];r.push.apply(r,e);var d=new(t.bind.apply(t,r));return n&&Ot(d,n.prototype),d}(t,arguments,Et(this).constructor)}return n.prototype=Object.create(t.prototype,{constructor:{value:n,enumerable:!1,writable:!0,configurable:!0}}),Ot(n,t)},wt(t)}function xt(){try{var t=!Boolean.prototype.valueOf.call(Reflect.construct(Boolean,[],function(){}))}catch(t){}return(xt=function(){return!!t})()}function Ot(t,e){return Ot=Object.setPrototypeOf?Object.setPrototypeOf.bind():function(t,e){return t.__proto__=e,t},Ot(t,e)}function Et(t){return Et=Object.setPrototypeOf?Object.getPrototypeOf.bind():function(t){return t.__proto__||Object.getPrototypeOf(t)},Et(t)}var It=function(t){function e(t){var n;return function(t,e){if(!(t instanceof e))throw new TypeError("Cannot call a class as a function")}(this,e),n=St(this,e,[t]),Object.setPrototypeOf(n,e.prototype),n.name=n.constructor.name,n}return function(t,e){if("function"!=typeof e&&null!==e)throw new TypeError("Super expression must either be null or a function");t.prototype=Object.create(e&&e.prototype,{constructor:{value:t,writable:!0,configurable:!0}}),Object.defineProperty(t,"prototype",{writable:!1}),e&&Ot(t,e)}(e,t),n=e,Object.defineProperty(n,"prototype",{writable:!1}),n;var n}(wt(Error)),Tt=new RegExp("(?:"+q()+")$","i");function At(t,e){var n="undefined"!=typeof Symbol&&t[Symbol.iterator]||t["@@iterator"];if(n)return(n=n.call(t)).next.bind(n);if(Array.isArray(t)||(n=function(t,e){if(t){if("string"==typeof t)return jt(t,e);var n={}.toString.call(t).slice(8,-1);return"Object"===n&&t.constructor&&(n=t.constructor.name),"Map"===n||"Set"===n?Array.from(t):"Arguments"===n||/^(?:Ui|I)nt(?:8|16|32)(?:Clamped)?Array$/.test(n)?jt(t,e):void 0}}(t))||e){n&&(t=n);var r=0;return function(){return r>=t.length?{done:!0}:{done:!1,value:t[r++]}}}throw new TypeError("Invalid attempt to iterate non-iterable instance.\nIn order to be iterable, non-array objects must have a [Symbol.iterator]() method.")}function jt(t,e){(null==e||e>t.length)&&(e=t.length);for(var n=0,r=Array(e);n<e;n++)r[n]=t[n];return r}var Ft={0:"0",1:"1",2:"2",3:"3",4:"4",5:"5",6:"6",7:"7",8:"8",9:"9","０":"0","１":"1","２":"2","３":"3","４":"4","５":"5","６":"6","７":"7","８":"8","９":"9","٠":"0","١":"1","٢":"2","٣":"3","٤":"4","٥":"5","٦":"6","٧":"7","٨":"8","٩":"9","۰":"0","۱":"1","۲":"2","۳":"3","۴":"4","۵":"5","۶":"6","۷":"7","۸":"8","۹":"9"};function kt(t){return Ft[t]}function Mt(t){for(var e,n="",r=At(t.split(""));!(e=r()).done;){var d=kt(e.value);d&&(n+=d)}return n}function Rt(t,e){var n="undefined"!=typeof Symbol&&t[Symbol.iterator]||t["@@iterator"];if(n)return(n=n.call(t)).next.bind(n);if(Array.isArray(t)||(n=function(t,e){if(t){if("string"==typeof t)return Dt(t,e);var n={}.toString.call(t).slice(8,-1);return"Object"===n&&t.constructor&&(n=t.constructor.name),"Map"===n||"Set"===n?Array.from(t):"Arguments"===n||/^(?:Ui|I)nt(?:8|16|32)(?:Clamped)?Array$/.test(n)?Dt(t,e):void 0}}(t))||e){n&&(t=n);var r=0;return function(){return r>=t.length?{done:!0}:{done:!1,value:t[r++]}}}throw new TypeError("Invalid attempt to iterate non-iterable instance.\nIn order to be iterable, non-array objects must have a [Symbol.iterator]() method.")}function Dt(t,e){(null==e||e>t.length)&&(e=t.length);for(var n=0,r=Array(e);n<e;n++)r[n]=t[n];return r}function _t(t){for(var e,n="",r=Rt(t.split(""));!(e=r()).done;){n+=Lt(e.value,n)||""}return n}function Lt(t,e,n){return"+"===t?e?void("function"==typeof n&&n("end")):"+":kt(t)}var Gt="(["+M+"]|[\\-\\.\\(\\)]?)",Bt=new RegExp("^\\+"+Gt+"*["+M+"]"+Gt+"*$","g"),Ut=new RegExp("^("+("["+M+"]+((\\-)*["+M+"])*")+"\\.)*"+("[a-zA-Z]+((\\-)*["+M+"])*")+"\\.?$","g"),Ht="tel:",Wt=";phone-context=";function Vt(t,e){var n,r=e.extractFormattedPhoneNumber,d=function(t){var e=t.indexOf(Wt);if(e<0)return null;var n=e+15;if(n>=t.length)return"";var r=t.indexOf(";",n);return r>=0?t.substring(n,r):t.substring(n)}(t);if(!function(t){return null===t||0!==t.length&&(Bt.test(t)||Ut.test(t))}(d))throw new It("NOT_A_NUMBER");if(null===d)n=r(t)||"";else{n="","+"===d.charAt(0)&&(n+=d);var i,o=t.indexOf(Ht);i=o>=0?o+4:0;var a=t.indexOf(Wt);n+=t.substring(i,a)}var u=n.indexOf(";isub=");if(u>0&&(n=n.substring(0,u)),""!==n)return n}var Kt=new RegExp("[+＋"+M+"]"),Yt=new RegExp("[^"+M+"#]+$");function Zt(t,e,n){e=e||{};var r=new s(n);if(e.defaultCountry&&!r.hasCountry(e.defaultCountry)){if(e.v2)throw new It("INVALID_COUNTRY");throw new Error("Unknown country: ".concat(e.defaultCountry))}var d=function(t,e,n){var r=Vt(t,{extractFormattedPhoneNumber:function(t){return function(t,e,n){if(!t)return;if(t.length>250){if(n)throw new It("TOO_LONG");return}if(!1===e)return t;var r=t.search(Kt);if(r<0)return;return t.slice(r).replace(Yt,"")}(t,n,e)}});if(!r)return{};if(!it(r))return function(t){return nt.test(t)}(r)?{error:"TOO_SHORT"}:{};var d=function(t){var e=t.search(Tt);if(e<0)return{};for(var n=t.slice(0,e),r=t.match(Tt),d=1;d<r.length;){if(r[d])return{number:n,ext:r[d]};d++}}(r);if(d.ext)return d;return{number:r}}(t,e.v2,e.extract),i=d.number,o=d.ext,a=d.error;if(!i){if(e.v2){if("TOO_SHORT"===a)throw new It("TOO_SHORT");throw new It("NOT_A_NUMBER")}return{}}var u=function(t,e,n,r){var d,i=Y(_t(t),void 0,e,n,r.metadata),o=i.countryCallingCodeSource,a=i.countryCallingCode,u=i.number;if(a)r.selectNumberingPlan(a);else{if(!u||!e&&!n)return{};e?(d=e,r.selectNumberingPlan(e),a=r.numberingPlan.callingCode()):(r.selectNumberingPlan(n),a=n)}if(!u)return{countryCallingCodeSource:o,countryCallingCode:a};var $=V(_t(u),void 0,r),l=$.nationalNumber,c=$.carrierCode,s=W(a,{nationalNumber:l,metadata:r});s&&(d=s,"001"===s||r.selectNumberingPlan(d));return{country:d,countryCallingCode:a,countryCallingCodeSource:o,nationalNumber:l,carrierCode:c}}(i,e.defaultCountry,e.defaultCallingCode,r),$=u.country,l=u.nationalNumber,c=u.countryCallingCode,f=u.countryCallingCodeSource,h=u.carrierCode;if(!r.hasSelectedNumberingPlan()){if(e.v2)throw new It("INVALID_COUNTRY");return{}}if(!l||l.length<2){if(e.v2)throw new It("TOO_SHORT");return{}}if(l.length>17){if(e.v2)throw new It("TOO_LONG");return{}}if(e.v2){var y=new Ct(c,l,r.metadata);return $&&(y.country=$),h&&(y.carrierCode=h),o&&(y.ext=o),y.__countryCallingCodeSource=f,y}var m=!!(e.extended?r.hasSelectedNumberingPlan():$)&&x(l,r.nationalNumberPattern());return e.extended?{country:$,countryCallingCode:c,carrierCode:h,valid:m,possible:!!m||!(!0!==e.extended||!r.possibleLengths()||!w(l,r)),phone:l,ext:o}:m?function(t,e,n){var r={country:t,phone:e};n&&(r.ext=n);return r}($,l,o):{}}function Xt(t){return Xt="function"==typeof Symbol&&"symbol"==typeof Symbol.iterator?function(t){return typeof t}:function(t){return t&&"function"==typeof Symbol&&t.constructor===Symbol&&t!==Symbol.prototype?"symbol":typeof t},Xt(t)}function Jt(t,e){var n=Object.keys(t);if(Object.getOwnPropertySymbols){var r=Object.getOwnPropertySymbols(t);e&&(r=r.filter(function(e){return Object.getOwnPropertyDescriptor(t,e).enumerable})),n.push.apply(n,r)}return n}function Qt(t){for(var e=1;e<arguments.length;e++){var n=null!=arguments[e]?arguments[e]:{};e%2?Jt(Object(n),!0).forEach(function(e){zt(t,e,n[e])}):Object.getOwnPropertyDescriptors?Object.defineProperties(t,Object.getOwnPropertyDescriptors(n)):Jt(Object(n)).forEach(function(e){Object.defineProperty(t,e,Object.getOwnPropertyDescriptor(n,e))})}return t}function zt(t,e,n){return(e=function(t){var e=function(t,e){if("object"!=Xt(t)||!t)return t;var n=t[Symbol.toPrimitive];if(void 0!==n){var r=n.call(t,e);if("object"!=Xt(r))return r;throw new TypeError("@@toPrimitive must return a primitive value.")}return("string"===e?String:Number)(t)}(t,"string");return"symbol"==Xt(e)?e:e+""}(e))in t?Object.defineProperty(t,e,{value:n,enumerable:!0,configurable:!0,writable:!0}):t[e]=n,t}function qt(t,e,n){return Zt(t,Qt(Qt({},e),{},{v2:!0}),n)}function te(t){return te="function"==typeof Symbol&&"symbol"==typeof Symbol.iterator?function(t){return typeof t}:function(t){return t&&"function"==typeof Symbol&&t.constructor===Symbol&&t!==Symbol.prototype?"symbol":typeof t},te(t)}function ee(t,e){var n=Object.keys(t);if(Object.getOwnPropertySymbols){var r=Object.getOwnPropertySymbols(t);e&&(r=r.filter(function(e){return Object.getOwnPropertyDescriptor(t,e).enumerable})),n.push.apply(n,r)}return n}function ne(t,e,n){return(e=function(t){var e=function(t,e){if("object"!=te(t)||!t)return t;var n=t[Symbol.toPrimitive];if(void 0!==n){var r=n.call(t,e);if("object"!=te(r))return r;throw new TypeError("@@toPrimitive must return a primitive value.")}return("string"===e?String:Number)(t)}(t,"string");return"symbol"==te(e)?e:e+""}(e))in t?Object.defineProperty(t,e,{value:n,enumerable:!0,configurable:!0,writable:!0}):t[e]=n,t}function re(t,e){return function(t){if(Array.isArray(t))return t}(t)||function(t,e){var n=null==t?null:"undefined"!=typeof Symbol&&t[Symbol.iterator]||t["@@iterator"];if(null!=n){var r,d,i,o,a=[],u=!0,$=!1;try{if(i=(n=n.call(t)).next,0===e);else for(;!(u=(r=i.call(n)).done)&&(a.push(r.value),a.length!==e);u=!0);}catch(t){$=!0,d=t}finally{try{if(!u&&null!=n.return&&(o=n.return(),Object(o)!==o))return}finally{if($)throw d}}return a}}(t,e)||function(t,e){if(t){if("string"==typeof t)return de(t,e);var n={}.toString.call(t).slice(8,-1);return"Object"===n&&t.constructor&&(n=t.constructor.name),"Map"===n||"Set"===n?Array.from(t):"Arguments"===n||/^(?:Ui|I)nt(?:8|16|32)(?:Clamped)?Array$/.test(n)?de(t,e):void 0}}(t,e)||function(){throw new TypeError("Invalid attempt to destructure non-iterable instance.\nIn order to be iterable, non-array objects must have a [Symbol.iterator]() method.")}()}function de(t,e){(null==e||e>t.length)&&(e=t.length);for(var n=0,r=Array(e);n<e;n++)r[n]=t[n];return r}function ie(t){var e,n,r,d=re(Array.prototype.slice.call(t),4),o=d[0],a=d[1],u=d[2],$=d[3];if("string"!=typeof o)throw new TypeError("A text for parsing must be a string.");if(e=o,a&&"string"!=typeof a){if(!i(a))throw new Error("Invalid second argument: ".concat(a));u?(n=a,r=u):r=a}else $?(n=u,r=$):(n=void 0,r=u),a&&(n=function(t){for(var e=1;e<arguments.length;e++){var n=null!=arguments[e]?arguments[e]:{};e%2?ee(Object(n),!0).forEach(function(e){ne(t,e,n[e])}):Object.getOwnPropertyDescriptors?Object.defineProperties(t,Object.getOwnPropertyDescriptors(n)):ee(Object(n)).forEach(function(e){Object.defineProperty(t,e,Object.getOwnPropertyDescriptor(n,e))})}return t}({defaultCountry:a},n));return{text:e,options:n,metadata:r}}function oe(){var t=ie(arguments);return qt(t.text,t.options,t.metadata)}function ae(t){return ae="function"==typeof Symbol&&"symbol"==typeof Symbol.iterator?function(t){return typeof t}:function(t){return t&&"function"==typeof Symbol&&t.constructor===Symbol&&t!==Symbol.prototype?"symbol":typeof t},ae(t)}function ue(t,e){var n=Object.keys(t);if(Object.getOwnPropertySymbols){var r=Object.getOwnPropertySymbols(t);e&&(r=r.filter(function(e){return Object.getOwnPropertyDescriptor(t,e).enumerable})),n.push.apply(n,r)}return n}function $e(t){for(var e=1;e<arguments.length;e++){var n=null!=arguments[e]?arguments[e]:{};e%2?ue(Object(n),!0).forEach(function(e){le(t,e,n[e])}):Object.getOwnPropertyDescriptors?Object.defineProperties(t,Object.getOwnPropertyDescriptors(n)):ue(Object(n)).forEach(function(e){Object.defineProperty(t,e,Object.getOwnPropertyDescriptor(n,e))})}return t}function le(t,e,n){return(e=function(t){var e=function(t,e){if("object"!=ae(t)||!t)return t;var n=t[Symbol.toPrimitive];if(void 0!==n){var r=n.call(t,e);if("object"!=ae(r))return r;throw new TypeError("@@toPrimitive must return a primitive value.")}return("string"===e?String:Number)(t)}(t,"string");return"symbol"==ae(e)?e:e+""}(e))in t?Object.defineProperty(t,e,{value:n,enumerable:!0,configurable:!0,writable:!0}):t[e]=n,t}function ce(t,e,n){e&&e.defaultCountry&&!N(e.defaultCountry,n)&&(e=$e($e({},e),{},{defaultCountry:void 0}));try{return qt(t,e,n)}catch(t){if(!(t instanceof It))throw t}}function se(){var t=ie(arguments);return ce(t.text,t.options,t.metadata)}function fe(t){return fe="function"==typeof Symbol&&"symbol"==typeof Symbol.iterator?function(t){return typeof t}:function(t){return t&&"function"==typeof Symbol&&t.constructor===Symbol&&t!==Symbol.prototype?"symbol":typeof t},fe(t)}function he(t,e){var n=Object.keys(t);if(Object.getOwnPropertySymbols){var r=Object.getOwnPropertySymbols(t);e&&(r=r.filter(function(e){return Object.getOwnPropertyDescriptor(t,e).enumerable})),n.push.apply(n,r)}return n}function ye(t){for(var e=1;e<arguments.length;e++){var n=null!=arguments[e]?arguments[e]:{};e%2?he(Object(n),!0).forEach(function(e){me(t,e,n[e])}):Object.getOwnPropertyDescriptors?Object.defineProperties(t,Object.getOwnPropertyDescriptors(n)):he(Object(n)).forEach(function(e){Object.defineProperty(t,e,Object.getOwnPropertyDescriptor(n,e))})}return t}function me(t,e,n){return(e=function(t){var e=function(t,e){if("object"!=fe(t)||!t)return t;var n=t[Symbol.toPrimitive];if(void 0!==n){var r=n.call(t,e);if("object"!=fe(r))return r;throw new TypeError("@@toPrimitive must return a primitive value.")}return("string"===e?String:Number)(t)}(t,"string");return"symbol"==fe(e)?e:e+""}(e))in t?Object.defineProperty(t,e,{value:n,enumerable:!0,configurable:!0,writable:!0}):t[e]=n,t}function ge(){var t=ie(arguments),e=t.text,n=t.options,r=t.metadata,d=ce(e,n=ye(ye({},n),{},{extract:!1}),r);return d&&d.isValid()||!1}function pe(t){return pe="function"==typeof Symbol&&"symbol"==typeof Symbol.iterator?function(t){return typeof t}:function(t){return t&&"function"==typeof Symbol&&t.constructor===Symbol&&t!==Symbol.prototype?"symbol":typeof t},pe(t)}function be(t,e){var n=Object.keys(t);if(Object.getOwnPropertySymbols){var r=Object.getOwnPropertySymbols(t);e&&(r=r.filter(function(e){return Object.getOwnPropertyDescriptor(t,e).enumerable})),n.push.apply(n,r)}return n}function ve(t){for(var e=1;e<arguments.length;e++){var n=null!=arguments[e]?arguments[e]:{};e%2?be(Object(n),!0).forEach(function(e){Ce(t,e,n[e])}):Object.getOwnPropertyDescriptors?Object.defineProperties(t,Object.getOwnPropertyDescriptors(n)):be(Object(n)).forEach(function(e){Object.defineProperty(t,e,Object.getOwnPropertyDescriptor(n,e))})}return t}function Ce(t,e,n){return(e=function(t){var e=function(t,e){if("object"!=pe(t)||!t)return t;var n=t[Symbol.toPrimitive];if(void 0!==n){var r=n.call(t,e);if("object"!=pe(r))return r;throw new TypeError("@@toPrimitive must return a primitive value.")}return("string"===e?String:Number)(t)}(t,"string");return"symbol"==pe(e)?e:e+""}(e))in t?Object.defineProperty(t,e,{value:n,enumerable:!0,configurable:!0,writable:!0}):t[e]=n,t}function Ne(){var t=ie(arguments),e=t.text,n=t.options,r=t.metadata,d=ce(e,n=ve(ve({},n),{},{extract:!1}),r);return d&&d.isPossible()||!1}function Pe(t){return Pe="function"==typeof Symbol&&"symbol"==typeof Symbol.iterator?function(t){return typeof t}:function(t){return t&&"function"==typeof Symbol&&t.constructor===Symbol&&t!==Symbol.prototype?"symbol":typeof t},Pe(t)}function Se(t,e){var n=Object.keys(t);if(Object.getOwnPropertySymbols){var r=Object.getOwnPropertySymbols(t);e&&(r=r.filter(function(e){return Object.getOwnPropertyDescriptor(t,e).enumerable})),n.push.apply(n,r)}return n}function we(t){for(var e=1;e<arguments.length;e++){var n=null!=arguments[e]?arguments[e]:{};e%2?Se(Object(n),!0).forEach(function(e){xe(t,e,n[e])}):Object.getOwnPropertyDescriptors?Object.defineProperties(t,Object.getOwnPropertyDescriptors(n)):Se(Object(n)).forEach(function(e){Object.defineProperty(t,e,Object.getOwnPropertyDescriptor(n,e))})}return t}function xe(t,e,n){return(e=function(t){var e=function(t,e){if("object"!=Pe(t)||!t)return t;var n=t[Symbol.toPrimitive];if(void 0!==n){var r=n.call(t,e);if("object"!=Pe(r))return r;throw new TypeError("@@toPrimitive must return a primitive value.")}return("string"===e?String:Number)(t)}(t,"string");return"symbol"==Pe(e)?e:e+""}(e))in t?Object.defineProperty(t,e,{value:n,enumerable:!0,configurable:!0,writable:!0}):t[e]=n,t}function Oe(){var t=ie(arguments),e=t.text,n=t.options,r=t.metadata;n=we(we({},n),{},{extract:!1});try{var d=qt(e,n,r),i=new s(r);i.selectNumberingPlan(d.country||d.countryCallingCode);var o=S(d.nationalNumber,void 0,i);if("IS_POSSIBLE"!==o)return o}catch(t){if(t instanceof It)return t.message;throw t}}function Ee(t){return Ee="function"==typeof Symbol&&"symbol"==typeof Symbol.iterator?function(t){return typeof t}:function(t){return t&&"function"==typeof Symbol&&t.constructor===Symbol&&t!==Symbol.prototype?"symbol":typeof t},Ee(t)}function Ie(t,e,n){return e&&function(t,e){for(var n=0;n<e.length;n++){var r=e[n];r.enumerable=r.enumerable||!1,r.configurable=!0,"value"in r&&(r.writable=!0),Object.defineProperty(t,Te(r.key),r)}}(t.prototype,e),Object.defineProperty(t,"prototype",{writable:!1}),t}function Te(t){var e=function(t,e){if("object"!=Ee(t)||!t)return t;var n=t[Symbol.toPrimitive];if(void 0!==n){var r=n.call(t,e);if("object"!=Ee(r))return r;throw new TypeError("@@toPrimitive must return a primitive value.")}return String(t)}(t,"string");return"symbol"==Ee(e)?e:e+""}function Ae(t,e){if(!(t instanceof e))throw new TypeError("Cannot call a class as a function")}var je=Ie(function t(e,n){var r=arguments.length>2&&void 0!==arguments[2]?arguments[2]:null,d=arguments.length>3&&void 0!==arguments[3]?arguments[3]:null;Ae(this,t),this.key=e,this.value=n,this.next=r,this.prev=d}),Fe=function(){return Ie(function t(){var e=arguments.length>0&&void 0!==arguments[0]?arguments[0]:10;Ae(this,t),this.size=0,this.limit=e,this.head=null,this.tail=null,this.cache={}},[{key:"put",value:function(t,e){if(this.ensureLimit(),this.head){var n=new je(t,e,this.head);this.head.prev=n,this.head=n}else this.head=this.tail=new je(t,e);this.cache[t]=this.head,this.size++}},{key:"get",value:function(t){if(this.cache[t]){var e=this.cache[t].value;return this.remove(t),this.put(t,e),e}console.log("Item not available in cache for key ".concat(t))}},{key:"ensureLimit",value:function(){this.size===this.limit&&this.remove(this.tail.key)}},{key:"remove",value:function(t){var e=this.cache[t];null!==e.prev?e.prev.next=e.next:this.head=e.next,null!==e.next?e.next.prev=e.prev:this.tail=e.prev,delete this.cache[t],this.size--}},{key:"clear",value:function(){this.head=null,this.tail=null,this.size=0,this.cache={}}}])}();function ke(t){return ke="function"==typeof Symbol&&"symbol"==typeof Symbol.iterator?function(t){return typeof t}:function(t){return t&&"function"==typeof Symbol&&t.constructor===Symbol&&t!==Symbol.prototype?"symbol":typeof t},ke(t)}function Me(t,e,n){return e&&function(t,e){for(var n=0;n<e.length;n++){var r=e[n];r.enumerable=r.enumerable||!1,r.configurable=!0,"value"in r&&(r.writable=!0),Object.defineProperty(t,Re(r.key),r)}}(t.prototype,e),Object.defineProperty(t,"prototype",{writable:!1}),t}function Re(t){var e=function(t,e){if("object"!=ke(t)||!t)return t;var n=t[Symbol.toPrimitive];if(void 0!==n){var r=n.call(t,e);if("object"!=ke(r))return r;throw new TypeError("@@toPrimitive must return a primitive value.")}return String(t)}(t,"string");return"symbol"==ke(e)?e:e+""}var De=function(){return Me(function t(e){!function(t,e){if(!(t instanceof e))throw new TypeError("Cannot call a class as a function")}(this,t),this.cache=new Fe(e)},[{key:"getPatternForRegExp",value:function(t){var e=this.cache.get(t);return e||(e=new RegExp("^"+t),this.cache.put(t,e)),e}}])}();function _e(t,e){if(t<0||e<=0||e<t)throw new TypeError;return"{".concat(t,",").concat(e,"}")}function Le(t,e){var n=e.search(t);return n>=0?e.slice(0,n):e}var Ge="   ᠎ - \u2028\u2029  　",Be="[".concat(Ge,"]"),Ue="[^".concat(Ge,"]"),He="[".concat("0-9٠-٩۰-۹߀-߉०-९০-৯੦-੯૦-૯୦-୯௦-௯౦-౯೦-೯൦-൯๐-๙໐-໙༠-༩၀-၉႐-႙០-៩᠐-᠙᥆-᥏᧐-᧙᪀-᪉᪐-᪙᭐-᭙᮰-᮹᱀-᱉᱐-᱙꘠-꘩꣐-꣙꤀-꤉꧐-꧙꩐-꩙꯰-꯹０-９","]"),We="A-Za-zªµºÀ-ÖØ-öø-ˁˆ-ˑˠ-ˤˬˮͰ-ʹͶͷͺ-ͽΆΈ-ΊΌΎ-ΡΣ-ϵϷ-ҁҊ-ԧԱ-Ֆՙա-ևא-תװ-ײؠ-يٮٯٱ-ۓەۥۦۮۯۺ-ۼۿܐܒ-ܯݍ-ޥޱߊ-ߪߴߵߺࠀ-ࠕࠚࠤࠨࡀ-ࡘࢠࢢ-ࢬऄ-हऽॐक़-ॡॱ-ॷॹ-ॿঅ-ঌএঐও-নপ-রলশ-হঽৎড়ঢ়য়-ৡৰৱਅ-ਊਏਐਓ-ਨਪ-ਰਲਲ਼ਵਸ਼ਸਹਖ਼-ੜਫ਼ੲ-ੴઅ-ઍએ-ઑઓ-નપ-રલળવ-હઽૐૠૡଅ-ଌଏଐଓ-ନପ-ରଲଳଵ-ହଽଡ଼ଢ଼ୟ-ୡୱஃஅ-ஊஎ-ஐஒ-கஙசஜஞடணதந-பம-ஹௐఅ-ఌఎ-ఐఒ-నప-ళవ-హఽౘౙౠౡಅ-ಌಎ-ಐಒ-ನಪ-ಳವ-ಹಽೞೠೡೱೲഅ-ഌഎ-ഐഒ-ഺഽൎൠൡൺ-ൿඅ-ඖක-නඳ-රලව-ෆก-ะาำเ-ๆກຂຄງຈຊຍດ-ທນ-ຟມ-ຣລວສຫອ-ະາຳຽເ-ໄໆໜ-ໟༀཀ-ཇཉ-ཬྈ-ྌက-ဪဿၐ-ၕၚ-ၝၡၥၦၮ-ၰၵ-ႁႎႠ-ჅჇჍა-ჺჼ-ቈቊ-ቍቐ-ቖቘቚ-ቝበ-ኈኊ-ኍነ-ኰኲ-ኵኸ-ኾዀዂ-ዅወ-ዖዘ-ጐጒ-ጕጘ-ፚᎀ-ᎏᎠ-Ᏼᐁ-ᙬᙯ-ᙿᚁ-ᚚᚠ-ᛪᜀ-ᜌᜎ-ᜑᜠ-ᜱᝀ-ᝑᝠ-ᝬᝮ-ᝰក-ឳៗៜᠠ-ᡷᢀ-ᢨᢪᢰ-ᣵᤀ-ᤜᥐ-ᥭᥰ-ᥴᦀ-ᦫᧁ-ᧇᨀ-ᨖᨠ-ᩔᪧᬅ-ᬳᭅ-ᭋᮃ-ᮠᮮᮯᮺ-ᯥᰀ-ᰣᱍ-ᱏᱚ-ᱽᳩ-ᳬᳮ-ᳱᳵᳶᴀ-ᶿḀ-ἕἘ-Ἕἠ-ὅὈ-Ὅὐ-ὗὙὛὝὟ-ώᾀ-ᾴᾶ-ᾼιῂ-ῄῆ-ῌῐ-ΐῖ-Ίῠ-Ῥῲ-ῴῶ-ῼⁱⁿₐ-ₜℂℇℊ-ℓℕℙ-ℝℤΩℨK-ℭℯ-ℹℼ-ℿⅅ-ⅉⅎↃↄⰀ-Ⱞⰰ-ⱞⱠ-ⳤⳫ-ⳮⳲⳳⴀ-ⴥⴧⴭⴰ-ⵧⵯⶀ-ⶖⶠ-ⶦⶨ-ⶮⶰ-ⶶⶸ-ⶾⷀ-ⷆⷈ-ⷎⷐ-ⷖⷘ-ⷞⸯ々〆〱-〵〻〼ぁ-ゖゝ-ゟァ-ヺー-ヿㄅ-ㄭㄱ-ㆎㆠ-ㆺㇰ-ㇿ㐀-䶵一-鿌ꀀ-ꒌꓐ-ꓽꔀ-ꘌꘐ-ꘟꘪꘫꙀ-ꙮꙿ-ꚗꚠ-ꛥꜗ-ꜟꜢ-ꞈꞋ-ꞎꞐ-ꞓꞠ-Ɦꟸ-ꠁꠃ-ꠅꠇ-ꠊꠌ-ꠢꡀ-ꡳꢂ-ꢳꣲ-ꣷꣻꤊ-ꤥꤰ-ꥆꥠ-ꥼꦄ-ꦲꧏꨀ-ꨨꩀ-ꩂꩄ-ꩋꩠ-ꩶꩺꪀ-ꪯꪱꪵꪶꪹ-ꪽꫀꫂꫛ-ꫝꫠ-ꫪꫲ-ꫴꬁ-ꬆꬉ-ꬎꬑ-ꬖꬠ-ꬦꬨ-ꬮꯀ-ꯢ가-힣ힰ-ퟆퟋ-ퟻ豈-舘並-龎ﬀ-ﬆﬓ-ﬗיִײַ-ﬨשׁ-זּטּ-לּמּנּסּףּפּצּ-ﮱﯓ-ﴽﵐ-ﶏﶒ-ﷇﷰ-ﷻﹰ-ﹴﹶ-ﻼＡ-Ｚａ-ｚｦ-ﾾￂ-ￇￊ-ￏￒ-ￗￚ-ￜ",Ve="[".concat(We,"]"),Ke=new RegExp(Ve),Ye="[".concat("$¢-¥֏؋৲৳৻૱௹฿៛₠-₹꠸﷼﹩＄￠￡￥￦","]"),Ze=new RegExp(Ye),Xe="[".concat("̀-ͯ҃-֑҇-ׇֽֿׁׂׅׄؐ-ًؚ-ٰٟۖ-ۜ۟-۪ۤۧۨ-ܑۭܰ-݊ަ-ް߫-߳ࠖ-࠙ࠛ-ࠣࠥ-ࠧࠩ-࡙࠭-࡛ࣤ-ࣾऀ-ंऺ़ु-ै्॑-ॗॢॣঁ়ু-ৄ্ৢৣਁਂ਼ੁੂੇੈੋ-੍ੑੰੱੵઁં઼ુ-ૅેૈ્ૢૣଁ଼ିୁ-ୄ୍ୖୢୣஂீ்ా-ీె-ైొ-్ౕౖౢౣ಼ಿೆೌ್ೢೣു-ൄ്ൢൣ්ි-ුූัิ-ฺ็-๎ັິ-ູົຼ່-ໍཱ༹༘༙༵༷-ཾྀ-྄྆྇ྍ-ྗྙ-ྼ࿆ိ-ူဲ-့္်ွှၘၙၞ-ၠၱ-ၴႂႅႆႍႝ፝-፟ᜒ-᜔ᜲ-᜴ᝒᝓᝲᝳ឴឵ិ-ួំ៉-៓៝᠋-᠍ᢩᤠ-ᤢᤧᤨᤲ᤹-᤻ᨘᨗᩖᩘ-ᩞ᩠ᩢᩥ-ᩬᩳ-᩿᩼ᬀ-ᬃ᬴ᬶ-ᬺᬼᭂ᭫-᭳ᮀᮁᮢ-ᮥᮨᮩ᯦᮫ᯨᯩᯭᯯ-ᯱᰬ-ᰳᰶ᰷᳐-᳔᳒-᳢᳠-᳨᳭᳴᷀-ᷦ᷼-᷿⃐-⃥⃜⃡-⃰⳯-⵿⳱ⷠ-〪ⷿ-゙゚〭꙯ꙴ-꙽ꚟ꛰꛱ꠂ꠆ꠋꠥꠦ꣄꣠-꣱ꤦ-꤭ꥇ-ꥑꦀ-ꦂ꦳ꦶ-ꦹꦼꨩ-ꨮꨱꨲꨵꨶꩃꩌꪰꪲ-ꪴꪷꪸꪾ꪿꫁ꫬꫭ꫶ꯥꯨ꯭ﬞ︀-️︠-︦","]"),Je=new RegExp(Xe),Qe=new RegExp("[\0--ÿĀ-ſḀ-ỿƀ-ɏ̀-ͯ]");function ze(t){return!(!Ke.test(t)&&!Je.test(t))&&Qe.test(t)}function qe(t){return"%"===t||Ze.test(t)}function tn(t,e,n){var r=!0,d=se(t,n);if(d||(r=!1,d=se(t,{defaultCallingCode:e.countryCallingCode},n)),!d)return"INVALID_NUMBER";if(e.ext){if(d.ext!==e.ext)return"NO_MATCH"}else if(d.ext)return"NO_MATCH";return r&&e.countryCallingCode!==d.countryCallingCode?"NO_MATCH":e.number===d.number?r?"EXACT_MATCH":"NSN_MATCH":0===e.nationalNumber.indexOf(d.nationalNumber)||0===d.nationalNumber.indexOf(e.nationalNumber)?"SHORT_NSN_MATCH":"NO_MATCH"}var en={POSSIBLE:function(t,e){return e.candidate,e.metadata,!0},VALID:function(t,e){var n=e.candidate;e.defaultCountry;var r=e.metadata;return!(!t.isValid()||!nn(t,n,r))},STRICT_GROUPING:function(t,e){var n=e.candidate,r=e.defaultCountry,d=e.metadata;return e.regExpCache,!(!t.isValid()||!nn(t,n,d)||dn(t,n)||!rn(t,{defaultCountry:r,metadata:d}))&&on()},EXACT_GROUPING:function(t,e){var n=e.candidate,r=e.defaultCountry,d=e.metadata;return e.regExpCache,!(!t.isValid()||!nn(t,n,d)||dn(t,n)||!rn(t,{defaultCountry:r,metadata:d}))&&on()}};function nn(t,e,n){for(var r=0;r<e.length-1;r++){var d=e.charAt(r);if("x"===d||"X"===d){var i=e.charAt(r+1);if("x"===i||"X"===i){if(r++,"NSN_MATCH"!==tn(e.substring(r),t,n))return!1}else{var o=Mt(e.substring(r));if(o){if(t.ext!==o)return!1}else if(t.ext)return!1}}}return!0}function rn(t,e){e.defaultCountry;var n=e.metadata;if("FROM_DEFAULT_COUNTRY"!==t.__countryCallingCodeSource)return!0;var r=new s(n);r.selectNumberingPlan(t.countryCallingCode),t.country||W(t.countryCallingCode,{nationalNumber:t.nationalNumber,metadata:r});var d=t.nationalNumber,i=ft(r.numberingPlan.formats(),d);return!i.nationalPrefixFormattingRule()||(!!r.numberingPlan.nationalPrefixIsOptionalWhenFormattingInNationalFormat()||(!i.usesNationalPrefix()||Boolean(t.nationalPrefix)))}function dn(t,e){var n=e.indexOf("/");if(n<0)return!1;var r=e.indexOf("/",n+1);return!(r<0)&&(!("FROM_NUMBER_WITH_PLUS_SIGN"===t.__countryCallingCodeSource||"FROM_NUMBER_WITHOUT_PLUS_SIGN"===t.__countryCallingCodeSource)||Mt(e.substring(0,n))!==t.countryCallingCode||e.slice(r+1).indexOf("/")>=0)}function on(t,e,n,r,d){throw new Error("This part of code hasn't been ported")}var an=/[\\/] *x/;function un(t){return Le(an,t)}var $n=/(?:(?:[0-3]?\d\/[01]?\d)|(?:[01]?\d\/[0-3]?\d))\/(?:[12]\d)?\d{2}/,ln=/[12]\d{3}[-/]?[01]\d[-/]?[0-3]\d +[0-2]\d$/,cn=/^:[0-5]\d/;function sn(t,e,n){if($n.test(t))return!1;if(ln.test(t)){var r=n.slice(e+t.length);if(cn.test(r))return!1}return!0}var fn="(\\[（［",hn=")\\]）］",yn="[^".concat(fn).concat(hn,"]"),mn="[".concat(fn).concat(D,"]"),gn=new RegExp("^"+mn),pn=_e(0,3),bn=new RegExp("^(?:[(\\[（［])?(?:"+yn+"+["+hn+"])?"+yn+"+(?:["+fn+"]"+yn+"+["+hn+"])"+pn+yn+"*$"),vn=/\d{1,5}-+\d{1,5}\s{0,4}\(\d{1,4}/;function Cn(t){return Cn="function"==typeof Symbol&&"symbol"==typeof Symbol.iterator?function(t){return typeof t}:function(t){return t&&"function"==typeof Symbol&&t.constructor===Symbol&&t!==Symbol.prototype?"symbol":typeof t},Cn(t)}function Nn(t,e){var n="undefined"!=typeof Symbol&&t[Symbol.iterator]||t["@@iterator"];if(n)return(n=n.call(t)).next.bind(n);if(Array.isArray(t)||(n=function(t,e){if(t){if("string"==typeof t)return Pn(t,e);var n={}.toString.call(t).slice(8,-1);return"Object"===n&&t.constructor&&(n=t.constructor.name),"Map"===n||"Set"===n?Array.from(t):"Arguments"===n||/^(?:Ui|I)nt(?:8|16|32)(?:Clamped)?Array$/.test(n)?Pn(t,e):void 0}}(t))||e){n&&(t=n);var r=0;return function(){return r>=t.length?{done:!0}:{done:!1,value:t[r++]}}}throw new TypeError("Invalid attempt to iterate non-iterable instance.\nIn order to be iterable, non-array objects must have a [Symbol.iterator]() method.")}function Pn(t,e){(null==e||e>t.length)&&(e=t.length);for(var n=0,r=Array(e);n<e;n++)r[n]=t[n];return r}function Sn(t,e,n){return e&&function(t,e){for(var n=0;n<e.length;n++){var r=e[n];r.enumerable=r.enumerable||!1,r.configurable=!0,"value"in r&&(r.writable=!0),Object.defineProperty(t,wn(r.key),r)}}(t.prototype,e),Object.defineProperty(t,"prototype",{writable:!1}),t}function wn(t){var e=function(t,e){if("object"!=Cn(t)||!t)return t;var n=t[Symbol.toPrimitive];if(void 0!==n){var r=n.call(t,e);if("object"!=Cn(r))return r;throw new TypeError("@@toPrimitive must return a primitive value.")}return String(t)}(t,"string");return"symbol"==Cn(e)?e:e+""}var xn=q(),On=["/+(.*)","(\\([^(]*)","(?:".concat(Be,"-|-").concat(Be,")").concat(Be,"*(.+)"),"[‒-―－]".concat(Be,"*(.+)"),"\\.+".concat(Be,"*([^.]+)"),"".concat(Be,"+(").concat(Ue,"+)")],En=_e(0,2),In=_e(0,4),Tn=_e(0,20),An="[".concat(R,"]")+In,jn=He+_e(1,20),Fn="(?:"+mn+An+")"+En+jn+"(?:"+An+jn+")"+Tn+"(?:"+xn+")?",kn=new RegExp("[^".concat("0-9²³¹¼-¾٠-٩۰-۹߀-߉०-९০-৯৴-৹੦-੯૦-૯୦-୯୲-୷௦-௲౦-౯౸-౾೦-೯൦-൵๐-๙໐-໙༠-༳၀-၉႐-႙፩-፼ᛮ-ᛰ០-៩៰-៹᠐-᠙᥆-᥏᧐-᧚᪀-᪉᪐-᪙᭐-᭙᮰-᮹᱀-᱉᱐-᱙⁰⁴-⁹₀-₉⅐-ↂↅ-↉①-⒛⓪-⓿❶-➓⳽〇〡-〩〸-〺㆒-㆕㈠-㈩㉈-㉏㉑-㉟㊀-㊉㊱-㊿꘠-꘩ꛦ-ꛯ꠰-꠵꣐-꣙꤀-꤉꧐-꧙꩐-꩙꯰-꯹０-９").concat(We,"#]+$")),Mn=Number.MAX_SAFE_INTEGER||Math.pow(2,53)-1,Rn=function(){return Sn(function t(){var e=arguments.length>0&&void 0!==arguments[0]?arguments[0]:"",n=arguments.length>1&&void 0!==arguments[1]?arguments[1]:{},r=arguments.length>2?arguments[2]:void 0;if(function(t,e){if(!(t instanceof e))throw new TypeError("Cannot call a class as a function")}(this,t),n={v2:n.v2,defaultCallingCode:n.defaultCallingCode,defaultCountry:n.defaultCountry&&N(n.defaultCountry,r)?n.defaultCountry:void 0,leniency:n.leniency||(n.extended?"POSSIBLE":"VALID"),maxTries:n.maxTries||Mn},!en[n.leniency])throw new TypeError('Unknown leniency: "'.concat(n.leniency,'"'));if("POSSIBLE"!==n.leniency&&"VALID"!==n.leniency)throw new TypeError('Invalid `leniency`: "'.concat(n.leniency,'". Supported values: "POSSIBLE", "VALID".'));if(n.maxTries<0)throw new TypeError("`maxTries` must be `>= 0`");this.text=e,this.options=n,this.metadata=r,this.leniency=en[n.leniency],this.maxTries=n.maxTries,this.PATTERN=new RegExp(Fn,"ig"),this.INNER_MATCHES=On.map(function(t){return new RegExp(t,"g")}),this.state="NOT_READY",this.searchIndex=0,this.regExpCache=new De(32)},[{key:"find",value:function(t){var e;for(this.PATTERN.lastIndex=t;this.maxTries>0&&null!==(e=this.PATTERN.exec(this.text));){var n=e[0],r=e.index;if(sn(n=un(n),r,this.text)){var d=this.parseAndVerify(n,r,this.text)||this.extractInnerMatch(n,r,this.text);if(d){if(this.options.v2)return{startsAt:d.startsAt,endsAt:d.endsAt,number:d.phoneNumber};var i=d.phoneNumber,o={startsAt:d.startsAt,endsAt:d.endsAt,phone:i.nationalNumber};return i.country?o.country=i.country:o.countryCallingCode=i.countryCallingCode,i.ext&&(o.ext=i.ext),o}}this.maxTries--}}},{key:"extractInnerMatch",value:function(t,e,n){for(var r,d=Nn(this.INNER_MATCHES);!(r=d()).done;){var i=r.value;i.lastIndex=0;for(var o=!0,a=void 0;this.maxTries>0&&null!==(a=i.exec(t));){if(o){var u=Le(kn,t.slice(0,a.index)),$=this.parseAndVerify(u,e,n);if($)return $;this.maxTries--,o=!1}var l=Le(kn,a[1]),c=t.indexOf(l,a.index),s=this.parseAndVerify(l,e+c,n);if(s)return s;this.maxTries--}}}},{key:"parseAndVerify",value:function(t,e,n){if(function(t,e,n,r){if(bn.test(t)&&!vn.test(t)){if("POSSIBLE"!==r){if(e>0&&!gn.test(t)){var d=n[e-1];if(qe(d)||ze(d))return!1}var i=e+t.length;if(i<n.length){var o=n[i];if(qe(o)||ze(o))return!1}}return!0}}(t,e,n,this.options.leniency)){var r=se(t,{extended:!0,defaultCountry:this.options.defaultCountry,defaultCallingCode:this.options.defaultCallingCode},this.metadata);if(r&&r.isPossible())return this.leniency(r,{candidate:t,defaultCountry:this.options.defaultCountry,metadata:this.metadata,regExpCache:this.regExpCache})?{startsAt:e,endsAt:e+t.length,phoneNumber:r}:void 0}}},{key:"hasNext",value:function(){return"NOT_READY"===this.state&&(this.lastMatch=this.find(this.searchIndex),this.lastMatch?(this.searchIndex=this.lastMatch.endsAt,this.state="READY"):this.state="DONE"),"READY"===this.state}},{key:"next",value:function(){if(!this.hasNext())throw new Error("No next element");var t=this.lastMatch;return this.lastMatch=null,this.state="NOT_READY",t}}])}();function Dn(){for(var t=ie(arguments),e=t.text,n=t.options,r=t.metadata,d=new Rn(e,n,r),i=[];d.hasNext();)i.push(d.next());return i}function _n(t){return _n="function"==typeof Symbol&&"symbol"==typeof Symbol.iterator?function(t){return typeof t}:function(t){return t&&"function"==typeof Symbol&&t.constructor===Symbol&&t!==Symbol.prototype?"symbol":typeof t},_n(t)}function Ln(t,e,n){return(e=function(t){var e=function(t,e){if("object"!=_n(t)||!t)return t;var n=t[Symbol.toPrimitive];if(void 0!==n){var r=n.call(t,e);if("object"!=_n(r))return r;throw new TypeError("@@toPrimitive must return a primitive value.")}return("string"===e?String:Number)(t)}(t,"string");return"symbol"==_n(e)?e:e+""}(e))in t?Object.defineProperty(t,e,{value:n,enumerable:!0,configurable:!0,writable:!0}):t[e]=n,t}function Gn(){var t=ie(arguments),e=t.text,n=t.options,r=t.metadata,d=new Rn(e,n,r);return Ln({},Symbol.iterator,function(){return{next:function(){return d.hasNext()?{done:!1,value:d.next()}:{done:!0}}}})}function Bn(t){return Bn="function"==typeof Symbol&&"symbol"==typeof Symbol.iterator?function(t){return typeof t}:function(t){return t&&"function"==typeof Symbol&&t.constructor===Symbol&&t!==Symbol.prototype?"symbol":typeof t},Bn(t)}function Un(t,e){var n=Object.keys(t);if(Object.getOwnPropertySymbols){var r=Object.getOwnPropertySymbols(t);e&&(r=r.filter(function(e){return Object.getOwnPropertyDescriptor(t,e).enumerable})),n.push.apply(n,r)}return n}function Hn(t){for(var e=1;e<arguments.length;e++){var n=null!=arguments[e]?arguments[e]:{};e%2?Un(Object(n),!0).forEach(function(e){Wn(t,e,n[e])}):Object.getOwnPropertyDescriptors?Object.defineProperties(t,Object.getOwnPropertyDescriptors(n)):Un(Object(n)).forEach(function(e){Object.defineProperty(t,e,Object.getOwnPropertyDescriptor(n,e))})}return t}function Wn(t,e,n){return(e=function(t){var e=function(t,e){if("object"!=Bn(t)||!t)return t;var n=t[Symbol.toPrimitive];if(void 0!==n){var r=n.call(t,e);if("object"!=Bn(r))return r;throw new TypeError("@@toPrimitive must return a primitive value.")}return("string"===e?String:Number)(t)}(t,"string");return"symbol"==Bn(e)?e:e+""}(e))in t?Object.defineProperty(t,e,{value:n,enumerable:!0,configurable:!0,writable:!0}):t[e]=n,t}function Vn(){for(var t=ie(arguments),e=t.text,n=t.options,r=t.metadata,d=new Rn(e,Hn(Hn({},n),{},{v2:!0}),r),i=[];d.hasNext();)i.push(d.next());return i}function Kn(t){return Kn="function"==typeof Symbol&&"symbol"==typeof Symbol.iterator?function(t){return typeof t}:function(t){return t&&"function"==typeof Symbol&&t.constructor===Symbol&&t!==Symbol.prototype?"symbol":typeof t},Kn(t)}function Yn(t,e){var n=Object.keys(t);if(Object.getOwnPropertySymbols){var r=Object.getOwnPropertySymbols(t);e&&(r=r.filter(function(e){return Object.getOwnPropertyDescriptor(t,e).enumerable})),n.push.apply(n,r)}return n}function Zn(t){for(var e=1;e<arguments.length;e++){var n=null!=arguments[e]?arguments[e]:{};e%2?Yn(Object(n),!0).forEach(function(e){Xn(t,e,n[e])}):Object.getOwnPropertyDescriptors?Object.defineProperties(t,Object.getOwnPropertyDescriptors(n)):Yn(Object(n)).forEach(function(e){Object.defineProperty(t,e,Object.getOwnPropertyDescriptor(n,e))})}return t}function Xn(t,e,n){return(e=function(t){var e=function(t,e){if("object"!=Kn(t)||!t)return t;var n=t[Symbol.toPrimitive];if(void 0!==n){var r=n.call(t,e);if("object"!=Kn(r))return r;throw new TypeError("@@toPrimitive must return a primitive value.")}return("string"===e?String:Number)(t)}(t,"string");return"symbol"==Kn(e)?e:e+""}(e))in t?Object.defineProperty(t,e,{value:n,enumerable:!0,configurable:!0,writable:!0}):t[e]=n,t}function Jn(){var t=ie(arguments),e=t.text,n=t.options,r=t.metadata,d=new Rn(e,Zn(Zn({},n),{},{v2:!0}),r);return Xn({},Symbol.iterator,function(){return{next:function(){return d.hasNext()?{done:!1,value:d.next()}:{done:!0}}}})}function Qn(t){return Qn="function"==typeof Symbol&&"symbol"==typeof Symbol.iterator?function(t){return typeof t}:function(t){return t&&"function"==typeof Symbol&&t.constructor===Symbol&&t!==Symbol.prototype?"symbol":typeof t},Qn(t)}function zn(t,e,n){return e&&function(t,e){for(var n=0;n<e.length;n++){var r=e[n];r.enumerable=r.enumerable||!1,r.configurable=!0,"value"in r&&(r.writable=!0),Object.defineProperty(t,qn(r.key),r)}}(t.prototype,e),Object.defineProperty(t,"prototype",{writable:!1}),t}function qn(t){var e=function(t,e){if("object"!=Qn(t)||!t)return t;var n=t[Symbol.toPrimitive];if(void 0!==n){var r=n.call(t,e);if("object"!=Qn(r))return r;throw new TypeError("@@toPrimitive must return a primitive value.")}return String(t)}(t,"string");return"symbol"==Qn(e)?e:e+""}var tr=function(){return zn(function t(e){var n=e.onCountryChange,r=e.onCallingCodeChange;!function(t,e){if(!(t instanceof e))throw new TypeError("Cannot call a class as a function")}(this,t),this.onCountryChange=n,this.onCallingCodeChange=r},[{key:"reset",value:function(t){var e=t.country,n=t.callingCode;this.international=!1,this.missingPlus=!1,this.IDDPrefix=void 0,this.callingCode=void 0,this.digits="",this.resetNationalSignificantNumber(),this.initCountryAndCallingCode(e,n)}},{key:"resetNationalSignificantNumber",value:function(){this.nationalSignificantNumber=this.getNationalDigits(),this.nationalSignificantNumberIsModified=!1,this.nationalPrefix=void 0,this.carrierCode=void 0,this.prefixBeforeNationalSignificantNumberThatIsNotNationalPrefix=void 0}},{key:"update",value:function(t){for(var e=0,n=Object.keys(t);e<n.length;e++){var r=n[e];this[r]=t[r]}}},{key:"initCountryAndCallingCode",value:function(t,e){this.setCountry(t),this.setCallingCode(e)}},{key:"setCountry",value:function(t){this.country=t,this.onCountryChange(t)}},{key:"setCallingCode",value:function(t){this.callingCode=t,this.onCallingCodeChange(t,this.country)}},{key:"startInternationalNumber",value:function(t,e){this.international=!0,this.initCountryAndCallingCode(t,e)}},{key:"appendDigits",value:function(t){this.digits+=t}},{key:"appendNationalSignificantNumberDigits",value:function(t){this.nationalSignificantNumber+=t}},{key:"getNationalDigits",value:function(){return this.international?this.digits.slice((this.IDDPrefix?this.IDDPrefix.length:0)+(this.callingCode?this.callingCode.length:0)):this.digits}},{key:"getDigitsWithoutInternationalPrefix",value:function(){return this.international&&this.IDDPrefix?this.digits.slice(this.IDDPrefix.length):this.digits}}])}();function er(t,e){var n="undefined"!=typeof Symbol&&t[Symbol.iterator]||t["@@iterator"];if(n)return(n=n.call(t)).next.bind(n);if(Array.isArray(t)||(n=function(t,e){if(t){if("string"==typeof t)return nr(t,e);var n={}.toString.call(t).slice(8,-1);return"Object"===n&&t.constructor&&(n=t.constructor.name),"Map"===n||"Set"===n?Array.from(t):"Arguments"===n||/^(?:Ui|I)nt(?:8|16|32)(?:Clamped)?Array$/.test(n)?nr(t,e):void 0}}(t))||e){n&&(t=n);var r=0;return function(){return r>=t.length?{done:!0}:{done:!1,value:t[r++]}}}throw new TypeError("Invalid attempt to iterate non-iterable instance.\nIn order to be iterable, non-array objects must have a [Symbol.iterator]() method.")}function nr(t,e){(null==e||e>t.length)&&(e=t.length);for(var n=0,r=Array(e);n<e;n++)r[n]=t[n];return r}var rr="x",dr=new RegExp(rr);function ir(t,e){if(e<1)return"";for(var n="";e>1;)1&e&&(n+=t),e>>=1,t+=t;return n+t}function or(t,e){return")"===t[e]&&e++,function(t){var e=[],n=0;for(;n<t.length;)"("===t[n]?e.push(n):")"===t[n]&&e.pop(),n++;var r=0,d="";e.push(t.length);for(var i=0,o=e;i<o.length;i++){var a=o[i];d+=t.slice(r,a),r=a+1}return d}(t.slice(0,e))}function ar(t,e,n){var r=n.metadata,d=n.shouldTryNationalPrefixFormattingRule,i=n.getSeparatorAfterNationalPrefix;if(new RegExp("^(?:".concat(e.pattern(),")$")).test(t.nationalSignificantNumber))return function(t,e,n){var r=n.metadata,d=n.shouldTryNationalPrefixFormattingRule,i=n.getSeparatorAfterNationalPrefix;if(t.nationalSignificantNumber,t.international,t.nationalPrefix,t.carrierCode,d(e)){var o=ur(t,e,{useNationalPrefixFormattingRule:!0,getSeparatorAfterNationalPrefix:i,metadata:r});if(o)return o}return ur(t,e,{useNationalPrefixFormattingRule:!1,getSeparatorAfterNationalPrefix:i,metadata:r})}(t,e,{metadata:r,shouldTryNationalPrefixFormattingRule:d,getSeparatorAfterNationalPrefix:i})}function ur(t,e,n){var r=n.metadata,d=n.useNationalPrefixFormattingRule,i=n.getSeparatorAfterNationalPrefix,o=J(t.nationalSignificantNumber,e,{carrierCode:t.carrierCode,useInternationalFormat:t.international,withNationalPrefix:d,metadata:r});if(d||(t.nationalPrefix?o=t.nationalPrefix+i(e)+o:t.prefixBeforeNationalSignificantNumberThatIsNotNationalPrefix&&(o=t.prefixBeforeNationalSignificantNumberThatIsNotNationalPrefix+" "+o)),function(t,e){return Mt(t)===e.getNationalDigits()}(o,t))return o}function $r(t){return $r="function"==typeof Symbol&&"symbol"==typeof Symbol.iterator?function(t){return typeof t}:function(t){return t&&"function"==typeof Symbol&&t.constructor===Symbol&&t!==Symbol.prototype?"symbol":typeof t},$r(t)}function lr(t,e,n){return e&&function(t,e){for(var n=0;n<e.length;n++){var r=e[n];r.enumerable=r.enumerable||!1,r.configurable=!0,"value"in r&&(r.writable=!0),Object.defineProperty(t,cr(r.key),r)}}(t.prototype,e),Object.defineProperty(t,"prototype",{writable:!1}),t}function cr(t){var e=function(t,e){if("object"!=$r(t)||!t)return t;var n=t[Symbol.toPrimitive];if(void 0!==n){var r=n.call(t,e);if("object"!=$r(r))return r;throw new TypeError("@@toPrimitive must return a primitive value.")}return String(t)}(t,"string");return"symbol"==$r(e)?e:e+""}var sr=function(){return lr(function t(){!function(t,e){if(!(t instanceof e))throw new TypeError("Cannot call a class as a function")}(this,t)},[{key:"parse",value:function(t){if(this.context=[{or:!0,instructions:[]}],this.parsePattern(t),1!==this.context.length)throw new Error("Non-finalized contexts left when pattern parse ended");var e=this.context[0],n=e.branches,r=e.instructions;if(n)return{op:"|",args:n.concat([mr(r)])};if(0===r.length)throw new Error("Pattern is required");return 1===r.length?r[0]:r}},{key:"startContext",value:function(t){this.context.push(t)}},{key:"endContext",value:function(){this.context.pop()}},{key:"getContext",value:function(){return this.context[this.context.length-1]}},{key:"parsePattern",value:function(t){if(!t)throw new Error("Pattern is required");var e=t.match(yr);if(e){var n=e[1],r=t.slice(0,e.index),d=t.slice(e.index+n.length);switch(n){case"(?:":r&&this.parsePattern(r),this.startContext({or:!0,instructions:[],branches:[]});break;case")":if(!this.getContext().or)throw new Error('")" operator must be preceded by "(?:" operator');if(r&&this.parsePattern(r),0===this.getContext().instructions.length)throw new Error('No instructions found after "|" operator in an "or" group');var i=this.getContext().branches;i.push(mr(this.getContext().instructions)),this.endContext(),this.getContext().instructions.push({op:"|",args:i});break;case"|":if(!this.getContext().or)throw new Error('"|" operator can only be used inside "or" groups');if(r&&this.parsePattern(r),!this.getContext().branches){if(1!==this.context.length)throw new Error('"branches" not found in an "or" group context');this.getContext().branches=[]}this.getContext().branches.push(mr(this.getContext().instructions)),this.getContext().instructions=[];break;case"[":r&&this.parsePattern(r),this.startContext({oneOfSet:!0});break;case"]":if(!this.getContext().oneOfSet)throw new Error('"]" operator must be preceded by "[" operator');this.endContext(),this.getContext().instructions.push({op:"[]",args:fr(r)});break;default:throw new Error("Unknown operator: ".concat(n))}d&&this.parsePattern(d)}else{if(hr.test(t))throw new Error("Illegal characters found in a pattern: ".concat(t));this.getContext().instructions=this.getContext().instructions.concat(t.split(""))}}}])}();function fr(t){for(var e=[],n=0;n<t.length;){if("-"===t[n]){if(0===n||n===t.length-1)throw new Error("Couldn't parse a one-of set pattern: ".concat(t));for(var r=t[n-1].charCodeAt(0)+1,d=t[n+1].charCodeAt(0)-1,i=r;i<=d;)e.push(String.fromCharCode(i)),i++}else e.push(t[n]);n++}return e}var hr=/[\(\)\[\]\?\:\|]/,yr=new RegExp("(\\||\\(\\?\\:|\\)|\\[|\\])");function mr(t){return 1===t.length?t[0]:t}function gr(t,e){var n="undefined"!=typeof Symbol&&t[Symbol.iterator]||t["@@iterator"];if(n)return(n=n.call(t)).next.bind(n);if(Array.isArray(t)||(n=function(t,e){if(t){if("string"==typeof t)return pr(t,e);var n={}.toString.call(t).slice(8,-1);return"Object"===n&&t.constructor&&(n=t.constructor.name),"Map"===n||"Set"===n?Array.from(t):"Arguments"===n||/^(?:Ui|I)nt(?:8|16|32)(?:Clamped)?Array$/.test(n)?pr(t,e):void 0}}(t))||e){n&&(t=n);var r=0;return function(){return r>=t.length?{done:!0}:{done:!1,value:t[r++]}}}throw new TypeError("Invalid attempt to iterate non-iterable instance.\nIn order to be iterable, non-array objects must have a [Symbol.iterator]() method.")}function pr(t,e){(null==e||e>t.length)&&(e=t.length);for(var n=0,r=Array(e);n<e;n++)r[n]=t[n];return r}function br(t){return br="function"==typeof Symbol&&"symbol"==typeof Symbol.iterator?function(t){return typeof t}:function(t){return t&&"function"==typeof Symbol&&t.constructor===Symbol&&t!==Symbol.prototype?"symbol":typeof t},br(t)}function vr(t,e,n){return e&&function(t,e){for(var n=0;n<e.length;n++){var r=e[n];r.enumerable=r.enumerable||!1,r.configurable=!0,"value"in r&&(r.writable=!0),Object.defineProperty(t,Cr(r.key),r)}}(t.prototype,e),Object.defineProperty(t,"prototype",{writable:!1}),t}function Cr(t){var e=function(t,e){if("object"!=br(t)||!t)return t;var n=t[Symbol.toPrimitive];if(void 0!==n){var r=n.call(t,e);if("object"!=br(r))return r;throw new TypeError("@@toPrimitive must return a primitive value.")}return String(t)}(t,"string");return"symbol"==br(e)?e:e+""}var Nr=function(){return vr(function t(e){!function(t,e){if(!(t instanceof e))throw new TypeError("Cannot call a class as a function")}(this,t),this.matchTree=(new sr).parse(e)},[{key:"match",value:function(t){var e=(arguments.length>1&&void 0!==arguments[1]?arguments[1]:{}).allowOverflow;if(!t)throw new Error("String is required");var n=Pr(t.split(""),this.matchTree,!0);if(n&&n.match&&delete n.matchedChars,!n||!n.overflow||e)return n}}])}();function Pr(t,e,n){if("string"==typeof e){var r=t.join("");return 0===e.indexOf(r)?t.length===e.length?{match:!0,matchedChars:t}:{partialMatch:!0}:0===r.indexOf(e)?n&&t.length>e.length?{overflow:!0}:{match:!0,matchedChars:t.slice(0,e.length)}:void 0}if(Array.isArray(e)){for(var d=t.slice(),i=0;i<e.length;){var o=Pr(d,e[i],n&&i===e.length-1);if(!o)return;if(o.overflow)return o;if(!o.match){if(o.partialMatch)return{partialMatch:!0};throw new Error("Unsupported match result:\n".concat(JSON.stringify(o,null,2)))}if(0===(d=d.slice(o.matchedChars.length)).length)return i===e.length-1?{match:!0,matchedChars:t}:{partialMatch:!0};i++}return n?{overflow:!0}:{match:!0,matchedChars:t.slice(0,t.length-d.length)}}switch(e.op){case"|":for(var a,u,$=gr(e.args);!(u=$()).done;){var l=Pr(t,u.value,n);if(l){if(l.overflow)return l;if(l.match)return{match:!0,matchedChars:l.matchedChars};if(!l.partialMatch)throw new Error("Unsupported match result:\n".concat(JSON.stringify(l,null,2)));a=!0}}return a?{partialMatch:!0}:void 0;case"[]":for(var c,s=gr(e.args);!(c=s()).done;){var f=c.value;if(t[0]===f)return 1===t.length?{match:!0,matchedChars:t}:n?{overflow:!0}:{match:!0,matchedChars:[f]}}return;default:throw new Error("Unsupported instruction tree: ".concat(e))}}function Sr(t){return Sr="function"==typeof Symbol&&"symbol"==typeof Symbol.iterator?function(t){return typeof t}:function(t){return t&&"function"==typeof Symbol&&t.constructor===Symbol&&t!==Symbol.prototype?"symbol":typeof t},Sr(t)}function wr(t,e){var n="undefined"!=typeof Symbol&&t[Symbol.iterator]||t["@@iterator"];if(n)return(n=n.call(t)).next.bind(n);if(Array.isArray(t)||(n=function(t,e){if(t){if("string"==typeof t)return xr(t,e);var n={}.toString.call(t).slice(8,-1);return"Object"===n&&t.constructor&&(n=t.constructor.name),"Map"===n||"Set"===n?Array.from(t):"Arguments"===n||/^(?:Ui|I)nt(?:8|16|32)(?:Clamped)?Array$/.test(n)?xr(t,e):void 0}}(t))||e){n&&(t=n);var r=0;return function(){return r>=t.length?{done:!0}:{done:!1,value:t[r++]}}}throw new TypeError("Invalid attempt to iterate non-iterable instance.\nIn order to be iterable, non-array objects must have a [Symbol.iterator]() method.")}function xr(t,e){(null==e||e>t.length)&&(e=t.length);for(var n=0,r=Array(e);n<e;n++)r[n]=t[n];return r}function Or(t,e,n){return e&&function(t,e){for(var n=0;n<e.length;n++){var r=e[n];r.enumerable=r.enumerable||!1,r.configurable=!0,"value"in r&&(r.writable=!0),Object.defineProperty(t,Er(r.key),r)}}(t.prototype,e),Object.defineProperty(t,"prototype",{writable:!1}),t}function Er(t){var e=function(t,e){if("object"!=Sr(t)||!t)return t;var n=t[Symbol.toPrimitive];if(void 0!==n){var r=n.call(t,e);if("object"!=Sr(r))return r;throw new TypeError("@@toPrimitive must return a primitive value.")}return String(t)}(t,"string");return"symbol"==Sr(e)?e:e+""}var Ir=ir("9",15),Tr=/[- ]/,Ar=new RegExp("["+R+"]*\\$1["+R+"]*(\\$\\d["+R+"]*)*$"),jr=function(){return Or(function t(e){e.state;var n=e.metadata;!function(t,e){if(!(t instanceof e))throw new TypeError("Cannot call a class as a function")}(this,t),this.metadata=n,this.resetFormat()},[{key:"resetFormat",value:function(){this.chosenFormat=void 0,this.template=void 0,this.nationalNumberTemplate=void 0,this.populatedNationalNumberTemplate=void 0,this.populatedNationalNumberTemplatePosition=-1}},{key:"reset",value:function(t,e){this.resetFormat(),t?(this.isNANP="1"===t.callingCode(),this.matchingFormats=t.formats(),e.nationalSignificantNumber&&this.narrowDownMatchingFormats(e)):(this.isNANP=void 0,this.matchingFormats=[])}},{key:"format",value:function(t,e){var n=this;if(function(t,e){return"IS_POSSIBLE"===S(t,void 0,e)}(e.nationalSignificantNumber,this.metadata))for(var r,d=wr(this.matchingFormats);!(r=d()).done;){var i=r.value,o=ar(e,i,{metadata:this.metadata,shouldTryNationalPrefixFormattingRule:function(t){return n.shouldTryNationalPrefixFormattingRule(t,{international:e.international,nationalPrefix:e.nationalPrefix})},getSeparatorAfterNationalPrefix:function(t){return n.getSeparatorAfterNationalPrefix(t)}});if(o)return this.resetFormat(),this.chosenFormat=i,this.setNationalNumberTemplate(o.replace(/\d/g,rr),e),this.populatedNationalNumberTemplate=o,this.populatedNationalNumberTemplatePosition=this.template.lastIndexOf(rr),o}return this.formatNationalNumberWithNextDigits(t,e)}},{key:"formatNationalNumberWithNextDigits",value:function(t,e){var n=this.chosenFormat,r=this.chooseFormat(e);if(r)return r===n?this.formatNextNationalNumberDigits(t):this.formatNextNationalNumberDigits(e.getNationalDigits())}},{key:"narrowDownMatchingFormats",value:function(t){var e=this,n=t.nationalSignificantNumber,r=t.nationalPrefix,d=t.international,i=n,o=i.length-3;o<0&&(o=0),this.matchingFormats=this.matchingFormats.filter(function(t){return e.formatSuits(t,d,r)&&e.formatMatches(t,i,o)}),this.chosenFormat&&-1===this.matchingFormats.indexOf(this.chosenFormat)&&this.resetFormat()}},{key:"formatSuits",value:function(t,e,n){return!(n&&!t.usesNationalPrefix()&&!t.nationalPrefixIsOptionalWhenFormattingInNationalFormat())&&!(!e&&!n&&t.nationalPrefixIsMandatoryWhenFormattingInNationalFormat())}},{key:"formatMatches",value:function(t,e,n){var r=t.leadingDigitsPatterns().length;if(0===r)return!0;n=Math.min(n,r-1);var d=t.leadingDigitsPatterns()[n];if(e.length<3)try{return void 0!==new Nr(d).match(e,{allowOverflow:!0})}catch(t){return console.error(t),!0}return new RegExp("^(".concat(d,")")).test(e)}},{key:"getFormatFormat",value:function(t,e){return e?t.internationalFormat():t.format()}},{key:"chooseFormat",value:function(t){for(var e,n=this,r=function(){var r=e.value;return n.chosenFormat===r?0:Ar.test(n.getFormatFormat(r,t.international))?n.createTemplateForFormat(r,t)?(n.chosenFormat=r,0):(n.matchingFormats=n.matchingFormats.filter(function(t){return t!==r}),1):1},d=wr(this.matchingFormats.slice());!(e=d()).done&&0!==r(););return this.chosenFormat||this.resetFormat(),this.chosenFormat}},{key:"createTemplateForFormat",value:function(t,e){if(!(t.pattern().indexOf("|")>=0)){var n=this.getTemplateForFormat(t,e);return n?(this.setNationalNumberTemplate(n,e),!0):void 0}}},{key:"getSeparatorAfterNationalPrefix",value:function(t){return this.isNANP||t&&t.nationalPrefixFormattingRule()&&Tr.test(t.nationalPrefixFormattingRule())?" ":""}},{key:"getInternationalPrefixBeforeCountryCallingCode",value:function(t,e){var n=t.IDDPrefix,r=t.missingPlus;return n?e&&!1===e.spacing?n:n+" ":r?"":"+"}},{key:"getTemplate",value:function(t){if(this.template){for(var e=-1,n=0,r=t.international?this.getInternationalPrefixBeforeCountryCallingCode(t,{spacing:!1}):"";n<r.length+t.getDigitsWithoutInternationalPrefix().length;)e=this.template.indexOf(rr,e+1),n++;return or(this.template,e+1)}}},{key:"setNationalNumberTemplate",value:function(t,e){this.nationalNumberTemplate=t,this.populatedNationalNumberTemplate=t,this.populatedNationalNumberTemplatePosition=-1,e.international?this.template=this.getInternationalPrefixBeforeCountryCallingCode(e).replace(/[\d\+]/g,rr)+ir(rr,e.callingCode.length)+" "+t:this.template=t}},{key:"getTemplateForFormat",value:function(t,e){var n=e.nationalSignificantNumber,r=e.international,d=e.nationalPrefix,i=e.prefixBeforeNationalSignificantNumberThatIsNotNationalPrefix,o=t.pattern();o=o.replace(/\[([^\[\]])*\]/g,"\\d").replace(/\d(?=[^,}][^,}])/g,"\\d");var a=Ir.match(o)[0];if(!(n.length>a.length)){var u=new RegExp("^"+o+"$"),$=n.replace(/\d/g,"9");u.test($)&&(a=$);var l,c=this.getFormatFormat(t,r);if(this.shouldTryNationalPrefixFormattingRule(t,{international:r,nationalPrefix:d})){var s=c.replace(X,t.nationalPrefixFormattingRule());if(Mt(t.nationalPrefixFormattingRule())===(d||"")+Mt("$1")&&(c=s,l=!0,d))for(var f=d.length;f>0;)c=c.replace(/\d/,rr),f--}var h=a.replace(new RegExp(o),c).replace(new RegExp("9","g"),rr);return l||(i?h=ir(rr,i.length)+" "+h:d&&(h=ir(rr,d.length)+this.getSeparatorAfterNationalPrefix(t)+h)),r&&(h=Z(h)),h}}},{key:"formatNextNationalNumberDigits",value:function(t){var e=function(t,e,n){for(var r,d=er(n.split(""));!(r=d()).done;){var i=r.value;if(t.slice(e+1).search(dr)<0)return;e=t.search(dr),t=t.replace(dr,i)}return[t,e]}(this.populatedNationalNumberTemplate,this.populatedNationalNumberTemplatePosition,t);if(e)return this.populatedNationalNumberTemplate=e[0],this.populatedNationalNumberTemplatePosition=e[1],or(this.populatedNationalNumberTemplate,this.populatedNationalNumberTemplatePosition+1);this.resetFormat()}},{key:"shouldTryNationalPrefixFormattingRule",value:function(t,e){var n=e.international,r=e.nationalPrefix;if(t.nationalPrefixFormattingRule()){var d=t.usesNationalPrefix();if(d&&r||!d&&!n)return!0}}}])}();function Fr(t){return Fr="function"==typeof Symbol&&"symbol"==typeof Symbol.iterator?function(t){return typeof t}:function(t){return t&&"function"==typeof Symbol&&t.constructor===Symbol&&t!==Symbol.prototype?"symbol":typeof t},Fr(t)}function kr(t,e){return function(t){if(Array.isArray(t))return t}(t)||function(t,e){var n=null==t?null:"undefined"!=typeof Symbol&&t[Symbol.iterator]||t["@@iterator"];if(null!=n){var r,d,i,o,a=[],u=!0,$=!1;try{if(i=(n=n.call(t)).next,0===e);else for(;!(u=(r=i.call(n)).done)&&(a.push(r.value),a.length!==e);u=!0);}catch(t){$=!0,d=t}finally{try{if(!u&&null!=n.return&&(o=n.return(),Object(o)!==o))return}finally{if($)throw d}}return a}}(t,e)||function(t,e){if(t){if("string"==typeof t)return Mr(t,e);var n={}.toString.call(t).slice(8,-1);return"Object"===n&&t.constructor&&(n=t.constructor.name),"Map"===n||"Set"===n?Array.from(t):"Arguments"===n||/^(?:Ui|I)nt(?:8|16|32)(?:Clamped)?Array$/.test(n)?Mr(t,e):void 0}}(t,e)||function(){throw new TypeError("Invalid attempt to destructure non-iterable instance.\nIn order to be iterable, non-array objects must have a [Symbol.iterator]() method.")}()}function Mr(t,e){(null==e||e>t.length)&&(e=t.length);for(var n=0,r=Array(e);n<e;n++)r[n]=t[n];return r}function Rr(t,e,n){return e&&function(t,e){for(var n=0;n<e.length;n++){var r=e[n];r.enumerable=r.enumerable||!1,r.configurable=!0,"value"in r&&(r.writable=!0),Object.defineProperty(t,Dr(r.key),r)}}(t.prototype,e),Object.defineProperty(t,"prototype",{writable:!1}),t}function Dr(t){var e=function(t,e){if("object"!=Fr(t)||!t)return t;var n=t[Symbol.toPrimitive];if(void 0!==n){var r=n.call(t,e);if("object"!=Fr(r))return r;throw new TypeError("@@toPrimitive must return a primitive value.")}return String(t)}(t,"string");return"symbol"==Fr(e)?e:e+""}var _r=new RegExp("^"+("["+R+M+"]+")+"$","i"),Lr="(?:[+＋]["+R+M+"]*|["+R+M+"]+)",Gr=new RegExp("[^"+R+M+"]+.*$"),Br=/[^\d\[\]]/,Ur=function(){return Rr(function t(e){var n=e.defaultCountry,r=e.defaultCallingCode,d=e.metadata,i=e.onNationalSignificantNumberChange;!function(t,e){if(!(t instanceof e))throw new TypeError("Cannot call a class as a function")}(this,t),this.defaultCountry=n,this.defaultCallingCode=r,this.metadata=d,this.onNationalSignificantNumberChange=i},[{key:"input",value:function(t,e){var n,r=function(t){var e=function(t){var e=function(t){var e,n=t.search(Lr);if(n<0)return;t=t.slice(n),"+"===t[0]&&(e=!0,t=t.slice(1));t=t.replace(Gr,""),e&&(t="+"+t);return t}(t)||"";if("+"===e[0])return[e.slice(1),!0];return[e]}(t),n=kr(e,2),r=n[0],d=n[1];_r.test(r)||(r="");return[r,d]}(t),d=kr(r,2),i=d[0],o=d[1],a=Mt(i);return o&&(e.digits||(e.startInternationalNumber(void 0,void 0),a||(n=!0))),a&&this.inputDigits(a,e),{digits:a,justLeadingPlus:n}}},{key:"inputDigits",value:function(t,e){var n=e.digits,r=n.length<3&&n.length+t.length>=3;if(e.appendDigits(t),r&&this.extractIddPrefix(e),this.isWaitingForCountryCallingCode(e)){if(!this.extractCountryCallingCode(e))return}else e.appendNationalSignificantNumberDigits(t);e.international||this.hasExtractedNationalSignificantNumber||this.extractNationalSignificantNumber(e.getNationalDigits(),function(t){return e.update(t)})}},{key:"isWaitingForCountryCallingCode",value:function(t){var e=t.international,n=t.callingCode;return e&&!n}},{key:"extractCountryCallingCode",value:function(t){var e=Y("+"+t.getDigitsWithoutInternationalPrefix(),t.country,this.defaultCountry,this.defaultCallingCode,this.metadata.metadata),n=e.countryCallingCode,r=e.number;if(n)return t.setCallingCode(n),t.update({nationalSignificantNumber:r}),!0}},{key:"reset",value:function(t){if(t){this.hasSelectedNumberingPlan=!0;var e=t._nationalPrefixForParsing();this.couldPossiblyExtractAnotherNationalSignificantNumber=e&&Br.test(e)}else this.hasSelectedNumberingPlan=void 0,this.couldPossiblyExtractAnotherNationalSignificantNumber=void 0}},{key:"extractNationalSignificantNumber",value:function(t,e){if(this.hasSelectedNumberingPlan){var n=G(t,this.metadata),r=n.nationalPrefix,d=n.nationalNumber,i=n.carrierCode;if(d!==t)return this.onExtractedNationalNumber(r,i,d,t,e),!0}}},{key:"extractAnotherNationalSignificantNumber",value:function(t,e,n){if(!this.hasExtractedNationalSignificantNumber)return this.extractNationalSignificantNumber(t,n);if(this.couldPossiblyExtractAnotherNationalSignificantNumber){var r=G(t,this.metadata),d=r.nationalPrefix,i=r.nationalNumber,o=r.carrierCode;if(i!==e)return this.onExtractedNationalNumber(d,o,i,t,n),!0}}},{key:"onExtractedNationalNumber",value:function(t,e,n,r,d){var i,o=!1,a=r.lastIndexOf(n);if(a<0||a!==r.length-n.length)o=!0;else{var u=r.slice(0,a);u&&u!==t&&(i=u)}d({nationalPrefix:t,carrierCode:e,nationalSignificantNumber:n,nationalSignificantNumberIsModified:o,prefixBeforeNationalSignificantNumberThatIsNotNationalPrefix:i}),this.hasExtractedNationalSignificantNumber=!0,this.onNationalSignificantNumberChange()}},{key:"reExtractNationalSignificantNumber",value:function(t){return!!this.extractAnotherNationalSignificantNumber(t.getNationalDigits(),t.nationalSignificantNumber,function(e){return t.update(e)})||(this.extractIddPrefix(t)||this.fixMissingPlus(t)?(this.extractCallingCodeAndNationalSignificantNumber(t),!0):void 0)}},{key:"extractIddPrefix",value:function(t){var e=t.international,n=t.IDDPrefix,r=t.digits;if(t.nationalSignificantNumber,!e&&!n){var d=L(r,this.defaultCountry,this.defaultCallingCode,this.metadata.metadata);return void 0!==d&&d!==r?(t.update({IDDPrefix:r.slice(0,r.length-d.length)}),this.startInternationalNumber(t,{country:void 0,callingCode:void 0}),!0):void 0}}},{key:"fixMissingPlus",value:function(t){if(!t.international){var e=K(t.digits,t.country,this.defaultCountry,this.defaultCallingCode,this.metadata.metadata).countryCallingCode;if(e)return t.update({missingPlus:!0}),this.startInternationalNumber(t,{country:t.country,callingCode:e}),!0}}},{key:"startInternationalNumber",value:function(t,e){var n=e.country,r=e.callingCode;t.startInternationalNumber(n,r),t.nationalSignificantNumber&&(t.resetNationalSignificantNumber(),this.onNationalSignificantNumberChange(),this.hasExtractedNationalSignificantNumber=void 0)}},{key:"extractCallingCodeAndNationalSignificantNumber",value:function(t){this.extractCountryCallingCode(t)&&this.extractNationalSignificantNumber(t.getNationalDigits(),function(e){return t.update(e)})}}])}();function Hr(t){return Hr="function"==typeof Symbol&&"symbol"==typeof Symbol.iterator?function(t){return typeof t}:function(t){return t&&"function"==typeof Symbol&&t.constructor===Symbol&&t!==Symbol.prototype?"symbol":typeof t},Hr(t)}function Wr(t,e){return function(t){if(Array.isArray(t))return t}(t)||function(t,e){var n=null==t?null:"undefined"!=typeof Symbol&&t[Symbol.iterator]||t["@@iterator"];if(null!=n){var r,d,i,o,a=[],u=!0,$=!1;try{if(i=(n=n.call(t)).next,0===e);else for(;!(u=(r=i.call(n)).done)&&(a.push(r.value),a.length!==e);u=!0);}catch(t){$=!0,d=t}finally{try{if(!u&&null!=n.return&&(o=n.return(),Object(o)!==o))return}finally{if($)throw d}}return a}}(t,e)||function(t,e){if(t){if("string"==typeof t)return Vr(t,e);var n={}.toString.call(t).slice(8,-1);return"Object"===n&&t.constructor&&(n=t.constructor.name),"Map"===n||"Set"===n?Array.from(t):"Arguments"===n||/^(?:Ui|I)nt(?:8|16|32)(?:Clamped)?Array$/.test(n)?Vr(t,e):void 0}}(t,e)||function(){throw new TypeError("Invalid attempt to destructure non-iterable instance.\nIn order to be iterable, non-array objects must have a [Symbol.iterator]() method.")}()}function Vr(t,e){(null==e||e>t.length)&&(e=t.length);for(var n=0,r=Array(e);n<e;n++)r[n]=t[n];return r}function Kr(t,e,n){return e&&function(t,e){for(var n=0;n<e.length;n++){var r=e[n];r.enumerable=r.enumerable||!1,r.configurable=!0,"value"in r&&(r.writable=!0),Object.defineProperty(t,Yr(r.key),r)}}(t.prototype,e),Object.defineProperty(t,"prototype",{writable:!1}),t}function Yr(t){var e=function(t,e){if("object"!=Hr(t)||!t)return t;var n=t[Symbol.toPrimitive];if(void 0!==n){var r=n.call(t,e);if("object"!=Hr(r))return r;throw new TypeError("@@toPrimitive must return a primitive value.")}return String(t)}(t,"string");return"symbol"==Hr(e)?e:e+""}var Zr=function(){return Kr(function t(e,n){!function(t,e){if(!(t instanceof e))throw new TypeError("Cannot call a class as a function")}(this,t),this.metadata=new s(n);var r=Wr(this.getCountryAndCallingCode(e),2),d=r[0],i=r[1];this.defaultCountry=d,this.defaultCallingCode=i,this.reset()},[{key:"getCountryAndCallingCode",value:function(t){var e,n;return t&&(i(t)?(e=t.defaultCountry,n=t.defaultCallingCode):e=t),e&&!this.metadata.hasCountry(e)&&(e=void 0),[e,n]}},{key:"input",value:function(t){var e=this.parser.input(t,this.state),n=e.digits;if(e.justLeadingPlus)this.formattedOutput="+";else if(n){var r;if(this.determineTheCountryIfNeeded(),this.state.nationalSignificantNumber&&this.formatter.narrowDownMatchingFormats(this.state),this.metadata.hasSelectedNumberingPlan()&&(r=this.formatter.format(n,this.state)),void 0===r&&this.parser.reExtractNationalSignificantNumber(this.state)){this.determineTheCountryIfNeeded();var d=this.state.getNationalDigits();d&&(r=this.formatter.format(d,this.state))}this.formattedOutput=r?this.getFullNumber(r):this.getNonFormattedNumber()}return this.formattedOutput}},{key:"reset",value:function(){var t=this;return this.state=new tr({onCountryChange:function(e){t.country=e},onCallingCodeChange:function(e,n){t.metadata.selectNumberingPlan(n||e),t.formatter.reset(t.metadata.numberingPlan,t.state),t.parser.reset(t.metadata.numberingPlan)}}),this.formatter=new jr({state:this.state,metadata:this.metadata}),this.parser=new Ur({defaultCountry:this.defaultCountry,defaultCallingCode:this.defaultCallingCode,metadata:this.metadata,state:this.state,onNationalSignificantNumberChange:function(){t.determineTheCountryIfNeeded(),t.formatter.reset(t.metadata.numberingPlan,t.state)}}),this.state.reset({country:this.defaultCountry,callingCode:this.defaultCallingCode}),this.formattedOutput="",this}},{key:"isInternational",value:function(){return this.state.international}},{key:"getCallingCode",value:function(){if(this.isInternational())return this.state.callingCode}},{key:"getCountryCallingCode",value:function(){return this.getCallingCode()}},{key:"getCountry",value:function(){if(this.state.digits)return this._getCountry()}},{key:"_getCountry",value:function(){return this.state.country}},{key:"determineTheCountryIfNeeded",value:function(){this.state.country&&!this.isCountryCallingCodeAmbiguous()||this.determineTheCountry()}},{key:"getFullNumber",value:function(t){var e=this;if(this.isInternational()){var n=function(t){return e.formatter.getInternationalPrefixBeforeCountryCallingCode(e.state,{spacing:!!t})+t},r=this.state.callingCode;return n(r?t?"".concat(r," ").concat(t):r:"".concat(this.state.getDigitsWithoutInternationalPrefix()))}return t}},{key:"getNonFormattedNationalNumberWithPrefix",value:function(){var t=this.state,e=t.nationalSignificantNumber,n=t.prefixBeforeNationalSignificantNumberThatIsNotNationalPrefix,r=t.nationalPrefix,d=e,i=n||r;return i&&(d=i+d),d}},{key:"getNonFormattedNumber",value:function(){var t=this.state.nationalSignificantNumberIsModified;return this.getFullNumber(t?this.state.getNationalDigits():this.getNonFormattedNationalNumberWithPrefix())}},{key:"getNonFormattedTemplate",value:function(){var t=this.getNonFormattedNumber();if(t)return t.replace(/[\+\d]/g,rr)}},{key:"isCountryCallingCodeAmbiguous",value:function(){var t=this.state.callingCode,e=this.metadata.getCountryCodesForCallingCode(t);return e&&e.length>1}},{key:"determineTheCountry",value:function(){var t=W(this.isInternational()?this.state.callingCode:this.defaultCallingCode,{nationalNumber:this.state.nationalSignificantNumber,metadata:this.metadata});t!==this.state.country&&(this.state.setCountry(t),t&&this.metadata.selectNumberingPlan(t))}},{key:"getNumberValue",value:function(){var t=this.state,e=t.digits,n=t.callingCode,r=t.country,d=t.nationalSignificantNumber;if(e)return this.isInternational()?n?"+"+n+d:"+"+e:r||n?"+"+(r?this.metadata.countryCallingCode():n)+d:void 0}},{key:"getNumber",value:function(){var t=this.state,e=t.nationalSignificantNumber,n=t.carrierCode,r=t.callingCode;if(e){var d=this._getCountry();if(d||r){if(d&&d===this.defaultCountry){var i=function(t,e,n){var r=n.getCountryCodesForCallingCode(t);if(r.length>1)return H(e,r,n.metadata)}(this.metadata.numberingPlan.callingCode(),e,this.metadata);i&&(d=i)}var o=new Ct(d||r,e,this.metadata.metadata);return n&&(o.carrierCode=n),o}}}},{key:"isPossible",value:function(){var t=this.getNumber();return!!t&&t.isPossible()}},{key:"isValid",value:function(){var t=this.getNumber();return!!t&&t.isValid()}},{key:"validateLength",value:function(){var t=this.state,e=t.digits,n=t.nationalSignificantNumber;if(!e)return"NOT_A_NUMBER";if(!this.metadata.numberingPlan)return"INVALID_COUNTRY";if(!n)return"TOO_SHORT";var r=S(n,void 0,this.metadata);return"IS_POSSIBLE"!==r?r:void 0}},{key:"getNationalNumber",value:function(){return this.state.nationalSignificantNumber}},{key:"getChars",value:function(){return(this.state.international?"+":"")+this.state.digits}},{key:"getTemplate",value:function(){return this.formatter.getTemplate(this.state)||this.getNonFormattedTemplate()||""}}])}();function Xr(t){return new s(t).getCountries()}function Jr(t,e,n){if(e[t])return new Ct(t,e[t],n)}function Qr(t,e,n){return n||(n=e,e=void 0),new Zr(e,n).input(t)}function zr(){return n(oe,arguments)}function qr(){return n(se,arguments)}function td(t,n){return Rn.call(this,t,n,e)}function ed(t){return Zr.call(this,t,e)}function nd(){return s.call(this,e)}function rd(t){return Ct.call(this,t,e)}td.prototype=Object.create(Rn.prototype,{}),td.prototype.constructor=td,ed.prototype=Object.create(Zr.prototype,{}),ed.prototype.constructor=ed,nd.prototype=Object.create(s.prototype,{}),nd.prototype.constructor=nd,rd.prototype=Ct.prototype,rd.prototype.constructor=rd,t.AsYouType=ed,t.DIGIT_PLACEHOLDER=rr,t.Metadata=nd,t.ParseError=It,t.PhoneNumber=rd,t.PhoneNumberMatcher=td,t.default=qr,t.findNumbers=function(){return n(Dn,arguments)},t.findPhoneNumbersInText=function(){return n(Vn,arguments)},t.formatIncompletePhoneNumber=function(){return n(Qr,arguments)},t.formatRFC3966=$t,t.getCountries=function(){return n(Xr,arguments)},t.getCountryCallingCode=function(){return n(C,arguments)},t.getExampleNumber=function(){return n(Jr,arguments)},t.getExtPrefix=function(){return n(v,arguments)},t.isPossiblePhoneNumber=function(){return n(Ne,arguments)},t.isSupportedCountry=function(){return n(N,arguments)},t.isValidPhoneNumber=function(){return n(ge,arguments)},t.parseDigits=Mt,t.parseIncompletePhoneNumber=_t,t.parsePhoneNumber=zr,t.parsePhoneNumberCharacter=Lt,t.parsePhoneNumberFromString=qr,t.parsePhoneNumberWithError=zr,t.parseRFC3966=function(t){for(var e,n,r,d=function(t,e){var n="undefined"!=typeof Symbol&&t[Symbol.iterator]||t["@@iterator"];if(n)return(n=n.call(t)).next.bind(n);if(Array.isArray(t)||(n=at(t))||e){n&&(t=n);var r=0;return function(){return r>=t.length?{done:!0}:{done:!1,value:t[r++]}}}throw new TypeError("Invalid attempt to iterate non-iterable instance.\nIn order to be iterable, non-array objects must have a [Symbol.iterator]() method.")}((t=t.replace(/^tel:/,"tel=")).split(";"));!(r=d()).done;){var i=ot(r.value.split("="),2),o=i[0],a=i[1];switch(o){case"tel":e=a;break;case"ext":n=a;break;case"phone-context":"+"===a[0]&&(e=a+e)}}if(!it(e))return{};var u={number:e};return n&&(u.ext=n),u},t.searchNumbers=function(){return n(Gn,arguments)},t.searchPhoneNumbersInText=function(){return n(Jn,arguments)},t.validatePhoneNumberLength=function(){return n(Oe,arguments)},Object.defineProperty(t,"__esModule",{value:!0})});
  return exports;
}
