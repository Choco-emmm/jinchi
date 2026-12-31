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
  el("launch").removeAttribute("href");
  el("open").hidden = el("cover-art").hidden = el("handoff").hidden = true;
  el("cover-art").removeAttribute("src");
  el("cover").classList.remove("ready");
  el("author").textContent = el("heading").textContent = el("receive").textContent = "";
  el("jump").replaceChildren();
  el("receive").setAttribute("aria-expanded", "false");
  chapters = [];
  lastPick = null;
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
function card(item, number) {
  const node = document.createElement("article");
  if (number) line(node, "b", String(number).padStart(2, "0"));
  const image = document.createElement("img");
  image.src = picture(item);
  image.alt = "";
  image.loading = "lazy";
  node.append(image);
  if (!number) line(node, "strong", item.section);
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
// The overview's art identifier is not a URL. Only bundled illustrations may be loaded.
const artwork = new Map([
  ...["b10_croissant","b02_rice_burger_strawberry","r09_omelet","n01_noodle_soup","d03_lemon","w05_salad"]
    .map(id => ["food_" + id, "../assets/food_" + id + ".webp"]),
  ...["b03_blueberry","b06_raisin","b07_pretzel_bun","b09_salt_roll","b12_baguette","braised_pork_rice",
    "d01_boba","d04_yogurt","d05_cake","d06_tart","d07_pudding","d08_icecream","r02_egg_fried_rice",
    "r03_thai_basil_rice","r04_curry_rice","tomato_egg_rice"]
    .map(id => ["food_" + id, "../trial/assets/food_" + id + ".webp"])
]);
function picture(item) {
  const words = [item.dish, item.name].join(" ");
  const choice = [
    [/蛋挞/, "d06_tart"], [/蛋糕/, "d05_cake"], [/贝果/, "b03_blueberry"],
    [/面包|烘焙|可颂|甜点/, "b10_croissant"], [/奶茶/, "d01_boba"], [/打抛/, "r03_thai_basil_rice"],
    [/沙拉|轻食/, "w05_salad"], [/面|粉|汤/, "n01_noodle_soup"], [/饭|餐|食堂/, "r09_omelet"]
  ].find(([pattern]) => pattern.test(words));
  return artwork.get(item.art) || (choice ? artwork.get("food_" + choice[1]) : "../assets/bowl.svg");
}
function nextAction(items) {
  if (items.every(i => i.kind === "activity" || i.times?.length || i.groupInfo)) return "用今吃接收开团提醒";
  if (items.every(i => i.kind === "stall" || i.kind === "place")) return "保存到今吃，方便记餐";
  if (items.every(i => /面包|烘焙|贝果|可颂/.test(i.name))) return "收藏到今吃，下次买";
  if (items.every(i => i.kind === "item")) return "收藏单品到今吃";
  return items.length > 1 ? "收藏食单到今吃" : "收藏到今吃";
}
let chapters = [], lastPick = null;
function syncChoices() {
  visible = chapters.flatMap(group => (!group.element.matches("details") || group.element.open) ? group.items : []);
  lastPick = null;
  el("pick").replaceChildren();
  el("draw").disabled = !visible.length;
  const count = chapters.reduce((n, g) => n + g.items.length, 0);
  el("count").textContent = count ? "共 " + count + " 条推荐" : "没找到，试试其他关键词或章节。";
  el("heading").textContent = visible.length ? "挑一挑 · " + visible.length : count ? "展开章节再翻牌" : "挑一挑";
}
function filter() {
  const query = el("search").value.trim().toLowerCase();
  const groups = new Map();
  for (const item of entries) {
    if (section && section !== item.section) continue;
    if (query && ![item.name,item.merchant,item.dish,item.location,item.campus,item.reason,item.intro,
        item.section,item.groupInfo,...(item.times || [])].some(v => v && v.toLowerCase().includes(query))) continue;
    const name = item.section || "";
    if (!groups.has(name)) groups.set(name, []);
    groups.get(name).push(item);
  }
  const host = el("cards"), jump = el("jump");
  host.replaceChildren();
  jump.replaceChildren(new Option("章节目录", ""));
  chapters = [];
  let number = 0;
  for (const [name, items] of groups) {
    const labeled = name || groups.size > 1;
    const element = document.createElement(labeled ? "details" : "div");
    if (labeled) {
      element.open = true;
      const label = name || "未分组";
      line(element, "summary", label + " · " + items.length);
      jump.add(new Option(label, String(chapters.length)));
      let expanded = element.open;
      element.ontoggle = () => {
        if (!element.isConnected || expanded === element.open) return;
        expanded = element.open;
        syncChoices();
      };
    }
    chapters.push({element, items});
    for (const item of items) element.append(card(item, ++number));
    host.append(element);
  }
  jump.hidden = chapters.length < 2;
  syncChoices();
}
el("jump").onchange = () => {
  const index = el("jump").value;
  if (!index) return;
  const target = chapters[Number(index)].element;
  target.open = true;
  target.querySelector("summary").focus({preventScroll:true});
  target.scrollIntoView({block:"start"});
  el("jump").value = "";
};
el("search").oninput = filter;
el("draw").onclick = () => {
  if (!visible.length) return;
  const pool = visible.length === 1 ? visible : visible.filter(i => i !== lastPick);
  lastPick = pool[Math.floor(Math.random() * pool.length)];
  el("pick").replaceChildren(card(lastPick));
};
function render(data) {
  const names = [...new Set([...(data.sections || []), ...data.entries.map(i => i.section)])]
    .filter(name => name && data.entries.some(i => i.section === name));
  const rank = new Map(names.map((name, index) => [name, index]));
  entries = [...data.entries].sort((a,b) => (rank.get(a.section) ?? names.length) - (rank.get(b.section) ?? names.length));
  const first = entries[0];
  el("cover").classList.add("ready");
  el("cover-art").src = picture(first);
  el("cover-art").hidden = false;
  const authors = [...new Set(entries.map(i => i.author).filter(Boolean))];
  el("author").textContent = [...authors, entries.length + " 条推荐"].join(" · ");
  el("receive").textContent = nextAction(entries);
  el("reader").hidden = false;
  el("removed").hidden = !(data.removedCount > 0);
  el("removed").textContent = data.removedCount > 0 ? "有 " + data.removedCount + " 条推荐已失效，其余仍可查看。" : "";
  const nav = el("sections");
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
function showHandoff() {
  if (!active) return;
  el("handoff").hidden = false;
  el("receive").setAttribute("aria-expanded", "true");
  el("handoff").scrollIntoView({block:"center"});
  el("launch").focus({preventScroll:true});
}
el("receive").onclick = showHandoff;
el("open").onclick = showHandoff;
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
    if (!items.length) return unavailable("removed");
    const work = items.every(i => i.work === items[0].work) ? items[0].work : "";
    el("stamp").textContent = data.private ? "私人分享" : "公开食单";
    el("title").textContent = items.length === 1 ? items[0].name : data.title || work || "朋友分享了 " + items.length + " 条推荐";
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
    el("open").hidden = false;
    el("launch").href = el("open").href = "jinchi://share/" + code;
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
  const code = active, text = "今吃食单【" + code + "】";
  try { await navigator.clipboard.writeText(text); if (active === code) el("hint").textContent = "已复制，请打开今吃。"; }
  catch { if (active === code) el("hint").textContent = "请长按复制 " + text; }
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
