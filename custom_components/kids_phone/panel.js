class KidsPanel extends HTMLElement {
  // Retain compatibility with saved policies while screen time is on the roadmap.
  get screenTime(){return false}
  generation=0;
  set hass(h) {
    const changed=this.h && (this.h.user?.id!==h.user?.id || this.h.connection!==h.connection);
    if(changed){this.advanced=false;this.contactsOpen=false;this.directoryChild=null;this.directoryPage=null}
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
    this.timer=setTimeout(()=>this.checkAccess(),5000);
  }
  async checkAccess(){
    if(!this.stamp || this.checking)return;
    this.checking=true;
    const generation=this.generation;
    clearTimeout(this.timer);
    this.deadline=setTimeout(()=>{if(generation===this.generation)this.lock()},5000);
    try{
      const result=await this.call("access",this.reportStamp?{reports:true}:{});
      if(generation!==this.generation)return;
      clearTimeout(this.deadline);
      this.checking=false;
      if(result?.accessStamp!==this.stamp){
        this.lock("Access changed. Refresh to load the current permissions.");
        return;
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
      el(area,"small","Pause optional apps during selected hours each week in the phone’s local time. Breaks only narrow the daily window. Calls stay available. Ordinary installs limit launcher shortcuts only.");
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
      const pairing=new Map(),confirmations=new Map(),devicePanels=new Map(),childPanels=new Map();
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
        el(b,"p",v.confirmed?"Last report "+(v.last?new Date(v.last*1000).toLocaleString():"pending"):"Enter the latest code from the phone. If it disappeared, unlock parent mode on the phone and choose Get replacement code. The original three-minute deadline still applies.");
        if(v.rollbackDetected){
          el(b,"p","Sync blocked. This phone reported policy "+v.status.revision+" ahead of the server. Isolate Home Assistant and follow the backup restore procedure. Editing the policy cannot clear this hold.");
          if(can("devices"))btn(b,"Revoke access",()=>confirm("Disconnect this phone? Local restrictions will remain.")&&save("revoke",{device:id}));
          continue;
        }
        repairEditor(b,id,v);
        if(v.confirmed)reportNotice(b);
        if(v.confirmed)el(b,"p","Agent report · "+v.freshness+" (stale after "+v.staleMinutes+" min)");
        if(v.confirmed && switchRule(d.children[v.child])?.state==="applied" && ["reported","pending"].includes(v.switchStatus))
          el(b,"p",v.switchStatus==="reported"?"Profile switch · Phone reported the saved revision. Verify restrictions on the phone.":
            "Profile switch · Waiting for the phone to report the new revision.");
        if(canReward && v.confirmed && d.children[v.child]?.rewardRule && !d.children[v.child].zoneRestricted && Object.hasOwn(rewardReports,v.rewardStatus))
          el(b,"p","Automation reward · "+rewardReports[v.rewardStatus]);
        if(canPause && v.confirmed && Object.hasOwn(pauseReports,v.pauseStatus))
          el(b,"p","Automation pause · "+pauseReports[v.pauseStatus]);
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
          if(!current)
            el(b,"small","Waiting for a recent report for this policy. Sync before relying on texting restrictions.");
          if(v.status?.textingModes!==true)
            el(b,"small","Texting mode support unconfirmed. Update both Kids Phone apps and sync."+
              (v.textingMode==="receive"?" Receive only falls back to no approved numbers on unsupported phones after sync.":""));
          else if(current)
            el(b,"small","Phone reports texting mode support. Check restrictions on the phone in kids mode.");
          if(current){
            const required={smsRead:"read",smsReceive:"receive"};
            if(v.textingMode==="approved")required.smsSend="send";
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
            const access=v.freshness==="recent"?v.status.exactAlarms:undefined;
            el(b,"small",access===true?
              "Alarms & reminders available. This does not confirm on-time enforcement.":
              access===false?
              "Alarms & reminders unavailable. Android may delay automatic return. In parent mode, open Alarms & reminders for Kids Phone Agent, then sync.":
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
              const mismatch=status.dns===false || (v.vpnRequested===true &&
                (status.vpn===false || status.vpnConfigured===false)) ||
                (v.vpnRequested===false && status.vpnConfigured===true);
              if(mismatch){
                el(b,"p","Network settings need attention. "+
                  (status.networkJournal===true?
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
        if(r.state!=="pending")continue;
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
          const pending=Object.entries(d.suggestions||{});
          const header=el(b,"div");header.className="directoryTitle";
          const title=el(header,"h2","Contacts");
          const child=select(b,"Viewing contacts for",Object.fromEntries(children.map(k=>[k,k])),
            children.includes(this.directoryChild)?this.directoryChild:pending[0]?.[1].child||children[0]);
          child.parentElement.className="childSelect";
          const switcher=el(b,"div");switcher.className="switcher";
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
          const requestsFor=k=>pending.filter(([,c])=>c.child===k);
          const renderChild=()=>{
            this.directoryChild=child.value;
            switcher.replaceChildren();
            children.forEach((k,i)=>{
              const node=pick(switcher,k,()=>{
                if(k===child.value||!discardDraft())return;
                child.value=k;
                openDirectory(this.directoryPage);
              },child.value===k);
              face(node,k,i);node.prepend(node.lastElementChild);
              if(requestsFor(k).length)el(node,"span",requestsFor(k).length).className="count";
            });
          };
          const go=page=>{if(discardDraft())openDirectory(page)};
          const start=(page,label)=>{
            this.directoryPage=page;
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
            if(args.action==="save")this.directoryPage="book";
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
            const previous=this.directoryPage;
            let modified=false;
            discardDraft=()=>!modified||confirm("Leave without saving this contact?");
            const stageForm=el(stage,"div");stageForm.className="sheet";
            stageForm.oninput=()=>{modified=true};
            el(stageForm,"h3",request?"Review contact":c.id?"Edit contact":"Add contact");
            const fields=el(stageForm,"div");fields.className="grid fields";
            const name=field(fields,"Contact name",c.name);
            const number=field(fields,"Phone with + and country code",c.number,"tel");
            number.readOnly=!!request||!!c.existing;
            const address=field(stageForm,"Postal address (optional)",c.address);
            name.maxLength=64; address.maxLength=160; number.maxLength=32;
            const scope=select(stageForm,"Share name, number and address with",
              {child:child.value+" only",family:"All children"},c.child===null?"family":"child");
            scope.disabled=!!c.existing;
            el(stageForm,"h4","Groups for "+child.value);
            const labels=el(stageForm,"div");labels.className="days";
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
                "Group changes apply only to "+child.value+".";
            };
            const access=el(stageForm,"div");
            const explain=()=>{
              preview();
              access.replaceChildren();
              const members=groups.filter((_,i)=>checks[i].checked);
              const value=number.value.replace(/[ ().-]/g,"");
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
              const value=number.value.replace(/[ ().-]/g,"");
              if(!name.value.trim()||!/^\+[1-9][0-9]{7,14}$/.test(value)){
                error.textContent="Enter a name and an international number starting with +.";return;
              }
              if(!c.existing && (value!==c.number || !c.id)){
                const targets=scope.value==="family"?children:[child.value];
                if(d.family.includes(value)||targets.some(k=>d.children[k].numbers.includes(value))){
                  error.textContent="Already approved. Edit the existing contact or check the number lists.";return;
                }
              }
              return commit({action:"save",id:c.id,existing:c.existing,request,name:name.value.trim(),number:value,
                address:address.value.trim(),family:scope.value==="family",groups:groups.filter((_,i)=>checks[i].checked)});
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
            for(const [key,label] of [["book","Address book"],["requests","Requests ("+waiting.length+")"],["groups","Groups"]])
              pick(tabs,label,()=>go(key),page===key);
            if(d.children[who].textZones)quick(tabs,"Texting policies",()=>go("policies"),"policyLink");
            const body=el(stage,"div");body.className="sheet";
            const person=(target,c,index)=>{
              const line=el(target,"div");line.className="person";
              face(line,c.name||"",index);
              const info=el(line,"div");el(info,"strong",c.name||"Add a name");
              el(info,"div",c.number);
              if(c.address)el(info,"small",c.address);
              for(const g of c.memberships?.[who]||[])el(info,"span",g).className="badge";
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
              const contacts=people();
              if(!contacts.length){
                const empty=el(body,"div");empty.className="empty";
                el(empty,"h3","Start your address book");
                el(empty,"p","Use Add contact to share a number with everyone or save it just for "+who+".");
                el(empty,"small","When "+who+" adds a friend on the phone, you can approve them in Requests.");
              }else{
                const search=field(body,"Find a contact","","search");search.placeholder="Name, number or address";
                const results=el(body,"div");
                const render=()=>{
                  results.replaceChildren();
                  for(const owner of [null,who]){
                    const matches=contacts.filter(c=>c.child===owner&&
                      [c.name,c.number,c.address].join(" ").toLowerCase().includes(search.value.toLowerCase()));
                    if(!matches.length)continue;
                    el(results,"h4",(owner===null?"Shared with everyone":owner+" only")+" · "+matches.length);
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
            }else show(page|| (requestsFor(child.value).length?"requests":"book"));
          };
          child.onchange=()=>{
            if(!discardDraft()){child.value=this.directoryChild;return}
            openDirectory(this.directoryPage);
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
        const count=Object.keys(d.suggestions||{}).length;
        tab("contacts","Contacts"+(count?" · "+count+" pending":""),"M5 3h15v18H5zM3 7h4M3 12h4M3 17h4M11 9a2 2 0 1 0 4 0 2 2 0 1 0-4 0M9 17q4-7 8 0",()=>openContacts());
        if(Object.values(d.children).some(c=>c.textZones))
          tab("policies","Policies","M3 6h6m4 0h8M3 12h12m4 0h2M3 18h3m4 0h11M9 4v4h4V4zM15 10v4h4v-4zM6 16v4h4v-4z",()=>openContacts("policies"));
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
            const state=v.rollbackDetected?"Sync blocked":!v.confirmed?"Waiting for confirmation":
              !v.status?"Waiting for first report":v.freshness!=="recent"?"Report out of date":
              v.status.revision!==d.revision?"Waiting for updated settings":
              v.status.parent===true?"Parent mode":v.status.owner===false?"Ordinary install · limited controls":
              v.status.kiosk===true?"Kiosk reported locked":"Check kiosk status";
            el(card,"p",state);
            if(v.last)el(card,"small","Last report "+new Date(v.last*1000).toLocaleString());
            secondary(card,phones.length>1?"Phone details · "+id.slice(-8):"Phone details",()=>openSettings(devicePanels.get(id)));
          }
          if(child.zoneRestricted || child.zoneMissing)el(card,"small","Check zone access before pairing.");
          else if(pairing.has(name)){
            const pair=()=>connect(name);
            if(!phones.length)btn(card,"Connect phone",pair);
            else if(phones.every(([,v])=>v.confirmed))secondary(card,"Pair another phone",pair);
          }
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
      if(resumeContacts && openDirectory && !this.advanced)openContacts(this.directoryPage);
    }catch{err()}
  }
}
customElements.define("kids-phone-panel",KidsPanel);
