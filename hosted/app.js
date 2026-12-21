"use strict";
const el = id => document.getElementById(id);
const money = n => "$" + (n / 100).toFixed(2);
const date = n => new Date(n * 1000).toLocaleString();
let state, busy = false;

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
  if (!p) return;
  const trial = p.kind === "trial";
  const end = date(p.end);
  const summary = !s.available ? "Cloud access ended. You can still export your data." :
    trial ? "Free trial ends " + end + ". No automatic charge." :
    (p.renew ? "Renews for " + money(s.price) + " on " : "Renewal off. Access ends ") + end + ".";
  el("status").textContent = el("term").textContent = summary;
  el("subscribe").hidden = !trial;
  el("stop").hidden = !s.available || !p.renew;
  el("cancel").hidden = !s.available || trial;
  el("value").textContent = p.cancelled !== null ? "Simulated refund issued · " + money(p.returned) :
    trial ? "No card on file." : s.available ? "Refund if you cancel now · " + money(s.quote) : "";
  const kids = Object.keys(s.children);
  el("child").hidden = !s.available;
  el("contact").hidden = !s.available || !kids.length;
  el("empty").hidden = !!kids.length || !s.available;
  el("profiles").replaceChildren(...s.profiles.map(name => new Option(name,name)));
  el("scope").replaceChildren(new Option("Whole family",""), ...kids.map(k=>new Option(k+" only",k)));
  function cards(id, rows) {
    el(id).replaceChildren(...rows.map(text => {
      const card = document.createElement("article");
      card.textContent = text;
      return card;
    }));
  }
  cards("people",kids.map(k=>k+" · "+s.children[k].profile+" · No phone paired"));
  cards("book",s.contacts.map(c=>[c.name,c.number,c.address,c.child || "Whole family"].filter(Boolean).join(" · ")));
  cards("history",s.events.slice().reverse().map(([event,cents,when])=>
    date(when)+" · "+event+(cents ? " · "+money(cents) : "")));
}
async function send(op, fields={}) {
  if (busy) return;
  busy = true;
  el("error").textContent = "";
  try {
    const response = await fetch("/api",{method:"POST",headers:{"Content-Type":"application/json"},
      body:JSON.stringify({op,period:state?.plan?.id,revision:state?.revision,...fields})});
    if (!response.ok) throw Error();
    state = await response.json();
    render(state);
    return true;
  } catch {
    el("error").textContent = op==="contact" ? "Check the number, including country code, and look for an existing contact." :
      "Couldn’t confirm this change. Refresh to check the latest status before trying again.";
    return false;
  } finally {busy = false;}
}
function confirmAction(title,detail,label,action) {
  el("title").textContent=title;
  el("detail").textContent=detail;
  el("yes").textContent=label;
  el("yes").onclick=()=>{el("confirm").close();action();};
  el("confirm").showModal();
}
el("no").onclick=()=>el("confirm").close();
el("start").onclick=()=>send("trial");
el("child").onsubmit=async e=>{
  e.preventDefault();
  if(await send("child",Object.fromEntries(new FormData(el("child"))))) el("child").reset();
};
el("contact").onsubmit=async e=>{
  e.preventDefault();
  const child=el("scope").value;
  if(await send("contact",{...Object.fromEntries(new FormData(el("contact"))),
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
el("export").onclick=()=>{
  const {children,contacts}=state;
  const link=document.createElement("a");
  link.href=URL.createObjectURL(new Blob([JSON.stringify({children,contacts},null,2)],{type:"application/json"}));
  link.download="family.json";
  link.click();
  setTimeout(()=>URL.revokeObjectURL(link.href),1000);
};
tab("family");
send("read");
