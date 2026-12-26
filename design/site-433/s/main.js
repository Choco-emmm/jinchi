"use strict";
const el = id => document.getElementById(id);
let active = null, timer, request = 0, draftCode = null;
function reset() {
  request++;
  clearTimeout(timer);
  active = null;
  el("open").removeAttribute("href");
  el("actions").hidden = el("retry").hidden = true;
  el("cards").replaceChildren();
  el("stamp").textContent = "今吃食单";
  el("title").textContent = "正在查看分享…";
  el("note").textContent = "";
  el("hint").textContent = "微信内无法打开？请在浏览器中打开，或复制口令到今吃的「发现食单」。";
}
function unavailable() {
  reset();
  el("title").textContent = "这份分享已失效";
  el("note").textContent = "分享可能已过期、撤销或下架。请向朋友索取新的口令。";
}
function line(card, tag, text) {
  if (!text) return;
  const node = document.createElement(tag);
  node.textContent = text;
  card.append(node);
}
async function load() {
  reset();
  const code = location.hash.slice(1), ticket = request;
  if (!/^[PMRSBIA][A-Za-z0-9_-]{22}$/.test(code)) return unavailable();
  try {
    const response = await fetch("/v1/shares/overview", {
      method:"POST", cache:"no-store", credentials:"omit", headers:{"Content-Type":"application/json"},
      body:JSON.stringify({code})
    });
    if (ticket !== request) return;
    if ([400,404,410].includes(response.status)) return unavailable();
    if (!response.ok) throw Error();
    const data = await response.json();
    if (ticket !== request) return;
    const remaining = data.private ? data.expires * 1000 - Date.now() : Infinity;
    if (remaining <= 0) return unavailable();
    const items = data.entries;
    el("stamp").textContent = data.private ? "私人分享" : "公开食单";
    el("title").textContent = items.length === 1 ? items[0].name : "朋友分享了 " + items.length + " 条推荐";
    el("note").textContent = data.private ? "持链接的人可以查看和转发。有效至 " + new Date(data.expires * 1000).toLocaleString("zh-CN") : "来自当前公开版本，打开今吃可以核对详情。";
    for (const item of items) {
      const card = document.createElement("article");
      if (items.length > 1) line(card, "h2", item.name);
      if (item.author) line(card, "strong", item.author + " · 《" + item.work + "》第 " + item.version + " 版");
      line(card, "p", [item.campus,item.location].filter(Boolean).join(" · "));
      line(card, "p", item.intro);
      line(card, "strong", [item.dish,item.price].filter(Boolean).join(" · "));
      line(card, "p", item.reason);
      for (const time of item.times || []) line(card, "p", time);
      if (card.childElementCount) el("cards").append(card);
    }
    if (draftCode !== code) {
      el("report").open = false;
      el("report-form").reset();
      el("report-result").textContent = "";
      draftCode = code;
    }
    active = code;
    el("open").href = "jinchi://share/" + code;
    el("actions").hidden = false;
    timer = setTimeout(load, Math.min(60000, remaining));
  } catch {
    if (ticket !== request) return;
    reset();
    el("title").textContent = "暂时无法查看";
    el("note").textContent = "请检查网络后重试。";
    el("retry").hidden = false;
  }
}
el("copy").onclick = async () => {
  if (!active) return;
  const text = "今吃食单【" + active + "】";
  try { await navigator.clipboard.writeText(text); el("hint").textContent = "已复制，请打开今吃。"; }
  catch { el("hint").textContent = "请长按复制 " + text; }
};
el("retry").onclick = load;
window.addEventListener("hashchange", load);
window.addEventListener("pagehide", reset);
window.addEventListener("pageshow", load);
document.addEventListener("visibilitychange", () => document.hidden ? reset() : load());

el("report-form").onsubmit = async event => {
  event.preventDefault();
  const message = el("complaint").value.trim(), code = active;
  if (!code || !message) return;
  const submit = event.currentTarget.querySelector("button");
  submit.disabled = true;
  try {
    const result = await fetch("/v1/shares/report", {
      method:"POST", credentials:"omit", headers:{"Content-Type":"application/json"},
      body:JSON.stringify({code, message})
    });
    if (!result.ok) throw Error();
    if (draftCode === code) {
      el("complaint").value = "";
      el("report-result").textContent = "已提交，管理员会核对这条分享。";
    }
  } catch {
    if (draftCode === code) el("report-result").textContent = "暂时无法提交，请稍后重试。";
  } finally { submit.disabled = false; }
};
