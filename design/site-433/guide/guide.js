// Stable fragments are also the share links. Keep #ai available for the provider tutorial.
const chapters = [
  ["start", "快速开始", "从第一家店到第一餐", [
    ["装好今吃", "在 Android 10 或更高版本的手机上从官网下载正式版 APK，按系统提示安装。无需注册，也不用先配 AI。以后升级，下载新版覆盖安装即可。"],
    ["加一家常吃的店", "点「＋」添加商家，填上店名，选「常驻外卖」并保存。没有冰箱，也可以从这一步开始。"],
    ["选好这一餐", "在「今日」选日期和餐段，点牌揭晓。去商家平台下单，吃完点「＋」里的「记一餐」，记下实付金额和评价。"]
  ], "本地记录留在这台手机里。换机前，记得导出带图个人 ZIP。"],
  ["shops", "商家", "把常点的店收进商家库", [
    ["先搜店名", "打开「商家」，搜一搜店名。已经收过的店，打开详情补充渠道入口就好。"],
    ["按购买方式添加", "点「＋」添加商家。随时能点的选常驻外卖，按场次接龙取餐的选校园团餐，等快递到货的选线上团购。"],
    ["留下回访线索", "补上平台和店铺入口，把喜欢的店标为「收藏」。下次选餐前，看看上次吃的菜和评价。"]
  ], "跳到平台首页时，粘贴店名搜索，核对分店再下单。"],
  ["cards", "翻牌与备选", "先留几家，再慢慢挑", [
    ["选餐次", "在「今日」选好日期和餐段，点「调整条件」缩小范围。临时条件只对这一餐生效。"],
    ["点牌揭晓", "点「换一家」继续翻，想回看就点「上一张」。遇到心动的，点「留备选」，再看下一家。"],
    ["比较后再决定", "打开本餐备选，对照价格、截单时间和取餐地点。选好点「就吃它」，按提示去商家下单，或用现货记餐。"]
  ], "翻牌和比较可离线使用。「AI 帮我选」根据长期偏好和单独输入另给建议，需要自行配置和授权。"],
  ["notifications", "团餐通知", "让开团消息出现在今吃", [
    ["打开通知详情", "允许微信发通知，确保目标群的新消息能在通知栏显示正文。今吃只能处理系统送达的通知，无法翻看完整群聊。"],
    ["授权并绑定来源", "在「我的 → 通知捕获设置」按提示授予通知使用权。从通知栏或最近群聊选择目标群，绑定到对应商家的发团来源。"],
    ["核对新活动", "收到新的开团通知后，到「开团·囤货 → 开团」查看。遇到待核实的活动，对照原文补齐菜品、截单时间和取餐点。"]
  ], "本地规则可以离线识别。通知可能漏发，临近截单请再看商家原消息。"],
  ["pickup", "跟团与取餐", "下单、待取餐、记一餐", [
    ["先在商家处下单", "打开校园团餐活动，核对场次、菜单和截单时间。到商家指定的群接龙或小程序完成下单。"],
    ["回今吃标记", "商家确认后，在本场活动标记「已跟团」，选实际取餐点。可用速记写下取餐号，无需另建团购订单。"],
    ["取到再记餐", "在「今日」的待取餐里查看时间与地点。拿到餐后确认取餐，吃完再记一餐，补充评价与实付金额。"]
  ], "标记「已跟团」只更新本机记录。今吃不会替你下单或付款。"],
  ["pantry", "截图入库与温区", "常温、冷藏和冷冻怎么分", [
    ["选一张清晰截图", "打开「开团·囤货 → 囤货」，点「截图识别」，选能看清品名和数量的订单截图。"],
    ["逐项确认入库", "对照到手的食物，改正品名、数量和单位，选常温、冷藏或冷冻。按包装补到期日，核对后确认入库。也可以点「＋ 入库」手动填。"],
    ["查看剩余空间", "展开「空间与在途排单」，按实际情况给各温区标上充裕、较满或已满。吃掉一份就扣减一份，余量归零会移出现货。"]
  ], "截图识别后还要手动确认。还在路上的食物先记在途，避免重复入库。"],
  ["transit", "在途", "包裹到了，再转为现货", [
    ["记下线上团购", "在商家处下单后，用「＋」记录跟团，选线上团购商家，填写商品、数量和预计收货日。"],
    ["查看在途排单", "打开「开团·囤货 → 囤货 → 空间与在途排单」。下单后尚未入库的商品列在在途，暂不计入现货。"],
    ["到货后入库", "收到包裹，清点实物，确认收货后点「已收到货」。核对对应跟团订单，点「一键入库」，再到现货里检查数量、温区和日期。"]
  ], "同一笔订单已转入现货，就不用再拿截图录一次。"],
  ["backup", "备份恢复", "换机时带上记录和照片", [
    ["旧手机留原件", "在「我的 → 备份与同校分享 → 个人全量备份」点「导出全量备份」。选带图 ZIP，检查数量和缺图提示。保管好原件，私下传一份副本到新手机。"],
    ["新手机恢复", "装好正式版，在同一入口选择恢复方式，再选 ZIP 副本。空白新机可选「清空恢复」，这会替换目标数据。如果已有记录，先另存新机备份。「增量合并」只补缺，保留本地编辑。"],
    ["重开今吃核对", "逐项检查商家、用餐记录和配图、订单、囤货及发团来源。核对无误后再停用旧机。按需重新授权通知、设置日历和模型密钥。"]
  ], "纯文本 JSON 不带照片。个人 ZIP 可能包含私人记录和截图，请勿发到群里。"],
  ["rules", "校园规则包", "分享前核对群名和备注", [
    ["逐家勾选", "在「我的 → 备份与同校分享 → 同校规则包」点「制作规则包」。只选想分享的商家和规则，按需勾选取餐点。"],
    ["分享前检查群名和备注", "逐项检查来源名称、链接、关键词、备注和地点。去掉能认出个人或私密群的信息，再把规则包 JSON 发给同学。"],
    ["导入先预览", "收到文件后，在同一入口点「导入同校清单」。预览商家、渠道、群规则和取餐点，核对与本地记录的差异，确认无误再导入。"]
  ], "规则包用于分享商家规则。给自己换机时，请用个人全量备份。"],
  ["ai", "AI 配置教程", "模型、密钥与测试连接", [
    ["选好服务商", "在服务商官网了解计费方式，创建 API 密钥。请保管好密钥，今吃官网不会向你索取。"],
    ["在手机上测试", "打开「我的 → AI 模型设置」，按服务商说明填写接口地址、模型名和密钥，测试连接。需要处理图片时，再点「测试识图」。"],
    ["按需授权", "使用前核对发送范围。推荐可能发送饮食偏好和用餐记录，识图可能发送截图。通知的智能增强和 AI 托管需要逐个来源授权。"]
  ], "不用 AI 也能添加商家、翻牌、手动记餐和管理现货。"],
  ["faq", "常见问题", "通知、后台和识别故障排查", [
    ["群里开团了，今吃没收到？", "先看通知栏有没有正文，再查通知使用权、绑定的群名和屏蔽词。群改名后要核对来源。漏掉的活动可手动补录。"],
    ["锁屏后提醒不及时？", "检查今吃的发送通知权限和系统勿扰设置。若系统限制后台运行，在电池设置里按需允许后台活动，再用新通知测试。"],
    ["截图识别不准？", "换用清晰原图，保留完整商品行，避开浮窗。核对每一项再确认。已入库的先查现货，缺少的可手动补录。"],
    ["翻不到牌？", "检查商家库里有没有可选的店，核对日期和餐段，再放宽本餐条件。团餐还要看这一场是否已截单。"]
  ], "安装包在微信或 QQ 里点不开时，用右上角菜单在系统浏览器打开官网。"]
];

const main = document.querySelector("main");
const contents = main.querySelector("section");
const nav = contents.querySelector("nav");
const search = contents.querySelector("input");
const clear = contents.querySelector("button");
const statusLine = contents.querySelector('[role="status"]');

function filter() {
  const query = search.value.trim().toLowerCase();
  let count = 0;
  chapters.forEach(([, ...content], index) => {
    const hit = content.flat(2).join(" ").toLowerCase().includes(query);
    nav.children[index].hidden = !hit;
    if (hit) count++;
  });
  clear.hidden = !search.value;
  statusLine.textContent = !query ? "" : count ? `找到 ${count} 个章节` : "没有找到相关章节，换个词试试";
}
search.addEventListener("input", filter);
search.addEventListener("keydown", event => {
  if (event.key === "Enter" && !event.isComposing) nav.querySelector("a:not([hidden])")?.click();
});
clear.addEventListener("click", () => {
  search.value = "";
  filter();
  search.focus();
});

chapters.forEach(([slug, title, intro], index) => {
  const link = document.createElement("a");
  link.href = "#" + slug;
  link.innerHTML = `<b>${String(index + 1).padStart(2, "0")}</b><span>${title}<small>${intro}</small></span>`;
  nav.append(link);
});

const viewer = document.querySelector("dialog");

function render() {
  viewer.close();
  const index = chapters.findIndex(([slug]) => location.hash === "#" + slug);
  if (index < 0) {
    main.replaceChildren(contents);

    filter();
  } else {
    const [slug, title, intro, steps, note] = chapters[index];
    const article = document.querySelector("#reader").content.firstElementChild.cloneNode(true);
    article.querySelector("h1").textContent = title;
    article.querySelector("p").textContent = intro;
    for (const [label, body] of steps) {
      const item = document.createElement("li");
      item.innerHTML = `<h2>${label}</h2>${body}`;
      article.querySelector("ol").append(item);
    }
    if (slug === "cards" || slug === "start") {
      const preview = document.createElement("button");
      preview.innerHTML = `<img src="../assets/today.png" width="1080" height="2136" alt="今日翻牌实机界面">放大查看 ↗`;
      preview.onclick = () => viewer.showModal();
      article.querySelector("ol").before(preview);
    }
    article.querySelector("aside").textContent = note;
    const next = chapters[index + 1];
    article.querySelector("footer").innerHTML = next
      ? `<a href="#${next[0]}">下一章 · ${next[1]} →</a>`
      : '<a href="#contents">回到目录 ↑</a>';
    if (slug === "faq") {
      article.querySelector("footer").innerHTML = chapters.slice(0, -1)
        .map(([id, name]) => `<a href="#${id}">${name}</a>`).join("") + article.querySelector("footer").innerHTML;
    }
    main.replaceChildren(article);
  }
  document.title = main.querySelector("h1").textContent + " · 今吃 Jinchi";
  main.querySelector("h1").focus({preventScroll: true});
  scrollTo(0, 0);
}
main.addEventListener("click", event => {
  if (event.target.closest('a[href="#contents"]')) search.value = "";
});
window.addEventListener("hashchange", render);
render();
