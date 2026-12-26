// Stable fragments are also the share links. Keep #ai available for the provider tutorial.
// Each step is [heading, htmlBody, optional [shotPath, altText, caption]].
const chapters = [
  ["start", "快速开始", "从第一家店到第一餐", [
    ["装好今吃", "在 Android 10 或更高版本的手机上从官网下载正式版 APK，按系统提示安装。无需注册，也不用先配 AI。以后升级，下载新版覆盖安装即可。"],
    ["加一家常吃的店", "点 ＋ 添加商家，填上店名，选常驻外卖并保存。没有冰箱，也可以从这一步开始。",
      ["shots/add-merchant.webp", "添加商家界面：填店名并选择购买方式", "添加商家界面"]],
    ["选好这一餐", "在今日选日期和餐段，点牌揭晓。去商家平台下单，吃完点 ＋ 里的记一餐，记下实付金额和评价。",
      ["shots/today-home.webp", "今日界面：选餐段并点牌揭晓", "今日选餐界面"]]
  ], "本地记录留在这台手机里。换机前，记得导出带图个人 ZIP。"],
  ["shops", "商家", "把常点的店收进商家库", [
    ["先搜店名", "打开商家页，搜一搜店名。已经收过的店，打开详情补充渠道入口就好。",
      ["shots/shops.webp", "商家库界面：搜索店名与查看收藏店铺", "商家库列表"]],
    ["按购买方式添加", "点 ＋ 添加商家。随时能点的选常驻外卖，按场次接龙取餐的选校园团餐，等快递到货的选线上团购。",
      ["shots/add-merchant.webp", "添加商家界面：选择常驻外卖、校园团餐或线上团购", "新建商家表单"]],
    ["留下回访线索", "补上平台和店铺入口，把喜欢的店标为收藏。下次选餐前，看看上次吃的菜和评价。"]
  ], "跳到平台首页时，粘贴店名搜索，核对分店再下单。"],
  ["cards", "翻牌与备选", "先留几家，再慢慢挑", [
    ["选餐次", "在今日选好日期和餐段，点调整条件缩小范围。临时条件只对这一餐生效。",
      ["shots/today-home.webp", "今日选餐界面：切换日期、餐段与本餐条件", "切换餐段与条件"]],
    ["点牌揭晓", "点换一家继续翻，想回看就点上一张。遇到心动的，点留备选，再看下一家。",
      ["shots/cards-reveal.webp", "今日翻牌揭晓界面：留备选、换一家或就吃这个", "翻牌揭晓界面"]],
    ["比较后再决定", "打开本餐备选，对照价格、截单时间和取餐地点。点「就吃这个」暂时选定，不会自动下单、记餐或扣库存。"]
  ], "翻牌和比较可离线使用。AI 帮我选根据长期偏好和单独输入另给建议，需要自行配置和授权。"],
  ["notifications", "团餐通知", "让开团消息出现在今吃", [
    ["打开通知详情", "允许微信发通知，确保目标群的新消息能在通知栏显示正文。不想被刷屏的话，群可保持免打扰，在微信群设置里开启 @我、@所有人、群公告通知（或把团长加入“关注的群成员”），攒够约 5 条通知就能在商家库一键自动配置。今吃只能处理系统送达的通知，无法翻看完整群聊。"],
    ["授权并绑定来源", "在我的 → 群消息识别按提示授予通知使用权。从通知栏或最近群聊选择目标群，绑定到对应商家的发团来源。",
      ["shots/notifications.webp", "群消息识别界面：管理通知使用权与已绑定的发团来源", "群消息识别设置"]],
    ["核对新活动", "收到新的开团通知后，到开团 → 列表查看。遇到待核实的活动，对照原文补齐菜品、截单时间和取餐点。",
      ["shots/pickup.webp", "开团列表界面：查看新识别的开团活动与截单时间", "开团活动列表"]]
  ], "本地规则可以离线识别。通知可能漏发，临近截单请再看商家原消息。"],
  ["pickup", "跟团与取餐", "下单、待取餐、记一餐", [
    ["先在商家处下单", "在开团 → 团餐日历按日期找活动，核对餐次、取餐点和截单时间。到商家指定的群接龙或小程序完成下单。",
      ["shots/pickup.webp", "开团列表界面：核对校园团餐场次、截单时间与跟团状态", "开团与跟团列表"]],
    ["回今吃标记", "商家确认后，在本场活动标记已跟团，选实际取餐点。可用速记写下取餐号，无需另建团购订单。"],
    ["取到再记餐", "在今日的待取餐里查看时间与地点。拿到餐后确认取餐，吃完再记一餐，补充评价与实付金额。",
      ["shots/today-home.webp", "今日界面：查看已跟团的待取餐时间与取餐点", "今日待取餐提醒"]]
  ], "标记已跟团只更新本机记录。"],
  ["pantry", "截图入库与温区", "常温、冷藏和冷冻怎么分", [
    ["选一张清晰截图", "在囤货 → 食品柜点截图识别，选择能看清品名和数量的订单截图。识别需要配置并授权 AI，未开启时可直接手动入库。",
      ["shots/pantry.webp", "囤货现货界面：点击截图识别或查看常温、冷藏与冷冻现货", "囤货与截图识别入口"]],
    ["逐项确认入库", "对照到手的食物，改正品名、数量和单位，选常温、冷藏或冷冻。按包装补到期日，核对后确认入库。也可以点 ＋ 入库手动填。"],
    ["查看剩余空间", "展开空间与在途排单，按实际情况给各温区标上充裕、较满或已满。吃掉一份就扣减一份，余量归零会移出现货。",
      ["shots/transit.webp", "空间与在途排单界面：查看常温、冷藏与冷冻剩余空间", "三温区空间状态"]]
  ], "截图识别后核对一下品名和到期日再确认入库。还在路上的食物先记在途，避免重复入库。"],
  ["transit", "在途", "包裹到了，再转为现货", [
    ["记下线上团购", "在商家处下单后，用 ＋ 记录跟团，选线上团购商家，填写商品、数量和预计收货日。",
      ["shots/pickup.webp", "开团列表界面：查看线上团购并记录跟团订单", "线上团购活动"]],
    ["查看在途排单", "在开团 → 团购日历查看开团和发货安排。打开囤货 → 在途，核对尚未入库的包裹。",
      ["shots/transit.webp", "空间与在途排单界面：查看尚未到货的在途包裹", "在途排单列表"]],
    ["到货后入库", "确认收货前，核对订单和每种商品的实收数量。只到了一部分，就按实收数量入库，余下的留在在途。到食品柜检查数量、温区和日期。",
      ["shots/pantry.webp", "囤货现货界面：到货一键入库后查看现货与到期日", "到货转为现货"]]
  ], "同一笔订单已转入现货，就不用再拿截图录一次。"],
  ["backup", "备份恢复", "换机时带上记录和照片", [
    ["旧手机留原件", "在我的 → 个人备份与恢复 → 个人全量备份点导出全量备份。选带图 ZIP，检查数量和缺图提示。保管好原件，私下传一份副本到新手机。",
      ["shots/backup.webp", "备份与同校分享界面：导出个人全量备份与选择恢复方式", "备份与恢复入口"]],
    ["新手机恢复", "装好正式版，在同一入口选择恢复方式，再选 ZIP 副本。空白新机可选清空恢复，这会替换目标数据。如果已有记录，先另存新机备份。增量合并只补缺，保留本地编辑。"],
    ["重开今吃核对", "逐项检查商家、用餐记录和配图、订单、囤货及发团来源。核对无误后再停用旧机。按需重新授权通知、设置日历和模型密钥。"]
  ], "备份不加密，可能包含文字联系方式和个人记录。JSON 不带照片，ZIP 可包含配图。给同学推荐商家请分享食单，别发送个人备份。"],
  ["rules", "分享与导入食单", "分享前核对群名和备注", [
    ["逐家勾选", "在我的 → 创作中心点制作食单。只选想分享的商家和规则，按需勾选取餐点。",
      ["shots/rules.webp", "制作规则包界面：勾选要分享的商家、发团规则与取餐点", "勾选商家制作规则包"]],
    ["分享前检查群名和备注", "逐项检查来源名称、链接、关键词、备注和地点。去掉能认出个人或私密群的信息，再把食单文件发给同学。"],
    ["导入先预览", "收到文件或从官网发现食单后，先在今吃预览。预览只显示商家、渠道、群规则和取餐点差异，不含联系方式；确认导入后才会获取所选商家的联系方式并在本机再次核对重复，确认前不会写入本机资料。",
      ["shots/backup.webp", "备份与同校分享界面：导入食单并先预览差异", "导入食单入口"]],
    ["留意停用提醒", "已导入的食单会检查联系方式停用提醒。提醒只提示你自行核对，不会自动删改本机独立保存的联系方式和群绑定。"],
    ["向食单作者反馈", "导入后在商家详情点向食单作者反馈，可对具体食单商家提交纠错或补充。多份食单合并到同店时先选作者；反馈只发给作者，不公开展示，也不进入管理员举报。作者在创作中心采纳到草稿或忽略，采纳不会自动投稿或发布。"]
  ], "食单用于分享商家和推荐。给自己换机时，请用个人全量备份。"],
  ["ai", "AI 配置教程", "DeepSeek 密钥与测试连接", [
    ["先看费用，再注册", '不用 AI 也能翻牌、管理囤货和手动记餐。测试连接和日常使用 AI 都可能收费。DeepSeek 按输入和输出的 Token 数计费，先看<a href="https://api-docs.deepseek.com/zh-cn/quick_start/pricing/">模型与价格</a>。打开 <a href="https://platform.deepseek.com/api_keys">DeepSeek 开放平台</a>，按页面提示注册、完成验证并登录，确认账户有可用余额。'],
    ["创建专用密钥", "在开放平台的 API keys 页面创建新密钥，可取名“今吃”。生成后立即复制，只粘贴到手机上的今吃 App。今吃官网不接收密钥。不要截图分享，若已泄露，请在平台撤销并重新创建。"],
    ["在今吃选 DeepSeek", `进入我的 → AI 模型设置，选择 DeepSeek 预设。在高级设置核对接口地址和模型名，再把密钥粘贴到 API Key 栏。
      <figure>
        <figcaption>AI 模型设置 · 字段示意</figcaption>
        <dl>
          <dt>模型平台</dt><dd>DeepSeek</dd>
          <dt>接口地址</dt><dd>https://api.deepseek.com</dd>
          <dt>模型名</dt><dd>deepseek-flash</dd>
          <dt>API Key</dt><dd>•••• •••• <small>仅在 App 内填写</small></dd>
        </dl>
        <strong>测试连接 <span>→</span> 连接成功 <span>→</span> 保存配置</strong>
      </figure>`,
      ["shots/ai-settings.webp", "AI 模型设置界面：选择 DeepSeek 预设并填写密钥", "AI 模型设置界面"]],
    ["测试通过后再保存", "点测试连接，今吃只向 DeepSeek 发送一条短测试文本。看到连接成功后点保存配置。需要识别图片时，另点测试识图，它只发送内置测试图。两项测试都不读取你的截图或群消息。"],
    ["连接失败怎么办？", '认证失败（401）先核对平台，重新粘贴完整密钥。余额不足（402）去平台查余额。请求过快（429）稍等再试。超时则检查网络和接口地址。更多情况见<a href="https://api-docs.deepseek.com/zh-cn/quick_start/error_codes/">官方错误码</a>。'],
    ["决定哪些内容可以发送", "使用 AI 推荐时，饮食偏好、用餐记录和默认开启的商家备注可能发给 DeepSeek，可在模型设置关闭备注外发。直接识图会发送所选图片，请先遮住个人信息。保存配置不会开启后台 AI 托管。通知智能增强和 AI 托管需逐个发团来源授权，可能发送通知正文和关联上下文。"]
  ], "不用 AI 也能正常使用翻牌、跟团、囤货和记餐；填写的密钥仅保存在本机。"],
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
  chapters.forEach(([, title, intro, steps, note], index) => {
    const stepText = steps.map(([h, b]) => h + " " + b).join(" ");
    const hit = `${title} ${intro} ${stepText} ${note}`.replace(/<[^>]+>/g, " ").toLowerCase().includes(query);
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
const viewerImg = viewer.querySelector("img");

function openShot(src, alt) {
  viewerImg.src = src;
  viewerImg.alt = alt;
  viewer.showModal();
}

function render() {
  viewer.close();
  const index = chapters.findIndex(([slug]) => location.hash === "#" + slug);
  if (index < 0) {
    main.replaceChildren(contents);
    filter();
  } else {
    const [, title, intro, steps, note] = chapters[index];
    const article = document.querySelector("#reader").content.firstElementChild.cloneNode(true);
    article.querySelector("h1").textContent = title;
    article.querySelector("p").textContent = intro;
    for (const [label, body, shot] of steps) {
      const item = document.createElement("li");
      item.innerHTML = `<h2>${label}</h2>${body}`;
      if (shot) {
        const [src, alt, caption] = shot;
        const btn = document.createElement("button");
        btn.type = "button";
        btn.className = "step-shot";
        btn.innerHTML = `<img src="${src}" loading="lazy" alt="${alt}"><span>${caption} · 点图放大 ↗</span>`;
        btn.onclick = () => openShot(src, alt);
        item.append(btn);
      }
      article.querySelector("ol").append(item);
    }
    article.querySelector("aside").textContent = note;
    const prev = chapters[index - 1];
    const next = chapters[index + 1];
    const links = [];
    if (prev) links.push(`<a href="#${prev[0]}">← 上一章 · ${prev[1]}</a>`);
    if (next) links.push(`<a href="#${next[0]}">下一章 · ${next[1]} →</a>`);
    else links.push('<a href="#contents">回到目录 ↑</a>');
    article.querySelector("footer").innerHTML = links.join("");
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
