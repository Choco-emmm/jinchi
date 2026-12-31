"use strict";
const el = id => document.getElementById(id);
let active = null, timer, expiryTimer, request = 0, draftCode = null;
let entries = [], visible = [], section = "", lastView = "";
function reset() {
  request++;
  clearTimeout(timer);
  clearTimeout(expiryTimer);
  active = null;
  el("open").removeAttribute("href");
  el("actions").hidden = el("retry").hidden = true;
  entries = visible = [];
  lastView = "";
  section = el("search").value = "";
  el("reader").hidden = true;
  for (const id of ["cards","pick","sections","removed","count"]) el(id).replaceChildren();
  el("stamp").textContent = "今吃食单";
  el("title").textContent = "正在查看分享…";
  el("note").textContent = "";
  el("hint").textContent = "微信内无法打开？请在浏览器中打开，或复制口令到今吃的「发现食单」。";
}
function unavailable(reason) {
  reset();
  el("title").textContent = ({expired:"这份分享已过期", revoked:"朋友已撤销分享", removed:"这份分享已下架"})[reason] || "这份分享已失效";
  el("note").textContent = "请向朋友索取新的口令。";
}
function line(card, tag, text) {
  if (!text) return;
  const node = document.createElement(tag);
  node.textContent = text;
  card.append(node);
}
function card(item) {
  const node = document.createElement("article");
  line(node, "strong", item.section);
  line(node, "h2", item.name);
  if (item.author) line(node, "strong", item.author + " · 《" + item.work + "》第 " + item.version + " 版");
  line(node, "p", [item.merchant,item.campus,item.location].filter(Boolean).join(" · "));
  line(node, "p", item.groupInfo);
  line(node, "p", item.intro);
  line(node, "strong", [item.dish,item.price].filter(Boolean).join(" · "));
  line(node, "p", item.reason);
  for (const time of item.times || []) line(node, "p", time);
  if (item.kind === "activity") {
    line(node, "p", "分享于 " + new Date(item.sharedAt * 1000).toLocaleString("zh-CN"));
    if (item.deadline) line(node, "p", "截单时间 " + new Date(item.deadline).toLocaleString("zh-CN"));
    const open = item.bookable === true && item.deadline > Date.now();
    line(node, "strong", open ? "按分享时信息尚可订，请向商家确认" :
      item.deadline && item.deadline <= Date.now() ? "已截单" : "暂不可订");
  }
  return node;
}
function filter() {
  const query = el("search").value.trim().toLowerCase();
  visible = entries.filter(item => (!section || item.section === section) &&
    [item.name,item.merchant,item.dish,item.location,item.campus,item.reason,item.intro]
      .some(value => value && value.toLowerCase().includes(query)));
  el("pick").replaceChildren();
  el("draw").disabled = !visible.length;
  el("count").textContent = visible.length ? "共 " + visible.length + " 条推荐" : "没有匹配的推荐，试试其他关键词或章节。";
  el("cards").replaceChildren(...visible.map(card));
}
el("search").oninput = filter;
el("draw").onclick = () => {
  if (visible.length) el("pick").replaceChildren(card(visible[Math.floor(Math.random() * visible.length)]));
};
function render(data) {
  entries = data.entries;
  el("reader").hidden = false;
  el("removed").hidden = !(data.removedCount > 0);
  el("removed").textContent = data.removedCount > 0 ? "有 " + data.removedCount + " 条推荐已失效，其余仍可查看。" : "";
  const nav = el("sections"), names = data.sections || [];
  nav.hidden = !names.length;
  nav.replaceChildren();
  if (!names.includes(section)) section = "";
  for (const name of ["", ...names]) {
    const button = document.createElement("button");
    button.textContent = name || "全部";
    button.setAttribute("aria-pressed", String(name === section));
    button.onclick = () => {
      section = name;
      for (const other of nav.children) other.setAttribute("aria-pressed", String(other === button));
      filter();
    };
    nav.append(button);
  }
  filter();
}
async function load(refresh = false) {
  if (refresh !== true) reset();
  const code = location.hash.slice(1), ticket = request;
  if (!/^[PMRSBIA][A-Za-z0-9_-]{22}$/.test(code)) return unavailable();
  try {
    const response = await fetch("/v1/shares/overview", {
      method:"POST", cache:"no-store", credentials:"omit", headers:{"Content-Type":"application/json"},
      body:JSON.stringify({code})
    });
    if (ticket !== request) return;
    if ([400,404,410].includes(response.status)) {
      const body = await response.json().catch(() => ({}));
      if (ticket === request) unavailable(body.error);
      return;
    }
    if (!response.ok) throw Error();
    const data = await response.json();
    if (ticket !== request) return;
    const remaining = data.private ? data.expires * 1000 - Date.now() : Infinity;
    if (remaining <= 0) return unavailable("expired");
    const items = data.entries;
    el("stamp").textContent = data.private ? "私人分享" : "公开食单";
    el("title").textContent = items.length === 1 ? items[0].name : "朋友分享了 " + items.length + " 条推荐";
    el("note").textContent = data.private ? "持链接的人可以查看和转发。有效至 " + new Date(data.expires * 1000).toLocaleString("zh-CN") : "来自当前公开版本，打开今吃可以核对详情。";
    const view = JSON.stringify(data);
    if (view !== lastView) {
      render(data);
      lastView = view;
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
    clearTimeout(expiryTimer);
    if (remaining <= 2147483647) expiryTimer = setTimeout(() => unavailable("expired"), remaining);
    const cutoff = Math.min(...items.filter(i => i.bookable && i.deadline > Date.now()).map(i => i.deadline));
    timer = setTimeout(() => {
      if (cutoff <= Date.now()) filter();
      load(true);
    }, Math.min(60000, cutoff - Date.now()));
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
