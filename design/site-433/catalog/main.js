const school = document.querySelector('#school');
const campus = document.querySelector('#campus');
const works = document.querySelector('#works');
const message = document.querySelector('[role=status]');
const retry = document.querySelector('#retry');

const reportPanel = document.querySelector('#report-panel');
const reportClose = document.querySelector('#report-close');
const reportTarget = document.querySelector('#report-target');
const reportKind = document.querySelector('#report-kind');
const reportCorrectionHint = document.querySelector('#report-correction-hint');
const reportForm = document.querySelector('#report-form');
const reportMerchant = document.querySelector('#report-merchant');
const reportField = document.querySelector('#report-field');
const reportName = document.querySelector('#report-name');
const reportContact = document.querySelector('#report-contact');
const reportClaim = document.querySelector('#report-claim');
const reportEvidence = document.querySelector('#report-evidence');
const reportError = document.querySelector('#report-error');
const reportSubmit = document.querySelector('#report-submit');
const reportResult = document.querySelector('#report-result');

const lookupForm = document.querySelector('#lookup-form');
const lookupId = document.querySelector('#lookup-id');
const lookupToken = document.querySelector('#lookup-token');
const lookupError = document.querySelector('#lookup-error');
const lookupResult = document.querySelector('#lookup-result');
const supplementForm = document.querySelector('#supplement-form');
const supplementNote = document.querySelector('#supplement-note');
const supplementError = document.querySelector('#supplement-error');
const supplementSubmit = document.querySelector('#supplement-submit');

const STATUS_LABELS = {
  submitted: '已受理，待核实',
  needs_supplement: '待补充材料',
  disabled: '已核实并立即停用',
  restored: '复核后已恢复',
  verified_ready: '已核实，待停用处理（旧状态）',
  rejected: '已驳回',
};

let catalog = [];
let aggregation = { merchants: [], dishes: [] };
let mode = 'lists';
let activeWork = null;

const modeButtons = Array.from(document.querySelectorAll('.mode-btn'));

function setMode(next) {
  mode = next;
  modeButtons.forEach(btn => btn.classList.toggle('active', btn.dataset.mode === mode));
  render();
}

function options(select, values, prompt) {
  select.replaceChildren(new Option(prompt, ''));
  for (const name of new Set(values)) select.add(new Option(name, name));
}

function line(tag, text) {
  const node = document.createElement(tag);
  node.textContent = text;
  return node;
}

function syncReportKind() {
  const isCorrection = reportKind.value === 'correction';
  reportCorrectionHint.hidden = !isCorrection;
  reportForm.hidden = isCorrection;
  reportSubmit.hidden = isCorrection;
}

function openReport(work) {
  activeWork = work;
  reportPanel.hidden = false;
  reportResult.hidden = true;
  reportError.hidden = true;
  reportKind.value = 'stop_sharing';
  syncReportKind();
  reportTarget.textContent = work.school + ' · ' + work.campus + ' · ' + work.name + '（作者 ' + work.author + '）';
  reportMerchant.replaceChildren();
  for (const m of work.merchants) {
    const label = m.name + (m.hasContacts ? '（附联系方式）' : '');
    reportMerchant.add(new Option(label, m.id));
  }
  reportPanel.scrollIntoView({ behavior: 'smooth', block: 'start' });
}

function renderStatus(container, report, receiptToken) {
  container.replaceChildren();
  container.hidden = false;
  const label = STATUS_LABELS[report.status] || report.status;
  container.append(
    line('p', '当前状态：' + label),
    line('p', '目标作品：' + report.school + ' · ' + report.campus + ' · ' + report.workName + ' · ' + report.merchantName),
    line('p', '受理编号：' + report.id),
  );
  if (receiptToken) {
    container.append(line('p', '查询回执码（请妥善保存）：' + receiptToken));
  }
  if (report.reason) {
    container.append(line('p', '简要理由：' + report.reason));
  }
  if (report.nextStep) {
    container.append(line('p', '后续建议：' + report.nextStep));
  }
  if (report.supplementCount > 0) {
    container.append(line('p', '已补充材料：' + report.supplementCount + ' 次'));
  }
}

function render() {
  works.replaceChildren();
  if (!school.value) { message.textContent = '请先选择学校'; return; }
  if (!campus.value) { message.textContent = '请选择校区'; return; }
  if (mode === 'lists') renderLists();
  else if (mode === 'merchants') renderMerchants();
  else renderDishes();
}

function campusMatches(item) {
  return item.school === school.value && item.campus === campus.value;
}

function renderLists() {
  const matches = catalog.filter(campusMatches);
  message.textContent = matches.length ? matches.length + ' 份食单 · 优先展示最近维护的食单' : '该校区暂无食单';
  for (const work of matches) {
    const card = document.createElement('article');
    const date = new Date(work.updated * 1000).toLocaleDateString('zh-CN');
    const action = document.createElement('button');
    action.type = 'button';
    action.className = 'secondary card-action';
    action.textContent = '申请停止分享联系方式';
    action.onclick = () => openReport(work);
    card.append(
      line('h2', work.name),
      line('small', work.author + ' · 第 ' + work.contentVersion + ' 版 · ' + date + ' 更新'),
      line('p', work.note || '暂无简介'),
    );
    if (Array.isArray(work.themes) && work.themes.length) {
      card.append(line('p', '主题：' + work.themes.join('、')));
    }
    const sourceItems = Array.isArray(work.items) && work.items.length ? work.items : (work.merchants || []);
    const dishLines = sourceItems
      .filter(m => m.recommendedDish && m.recommendedDish.name)
      .map(m => {
        const dish = m.recommendedDish;
        const parts = [m.name + ' · ' + dish.name];
        if (dish.price) parts.push(dish.price);
        if (dish.reason) parts.push(dish.reason);
        return parts.join('，');
      });
    if (Array.isArray(work.recommendations)) {
      for (const rec of work.recommendations) {
        if (!rec || !rec.name) continue;
        const prefix = rec.merchantName ? (rec.merchantName + ' · ' + rec.name) : rec.name;
        const parts = [prefix];
        if (rec.price) parts.push(rec.price);
        if (rec.reason) parts.push(rec.reason);
        dishLines.push(parts.join('，'));
      }
    }
    card.append(
line('p', work.merchants.length + ' 家商家' + (work.contactMerchantCount ? '（' + work.contactMerchantCount + ' 家附联系方式）' : '') + ' · ' + (work.importCount || 0) + ' 次导入 · ' + work.merchants.map(m => m.name).join('、')),
    );
    for (const dishLine of dishLines) card.append(line('p', dishLine));
    card.append(action);
    works.append(card);
  }
}

function renderRecommenders(list) {
  const out = [];
  for (const reco of list) {
    const date = new Date(reco.updated * 1000).toLocaleDateString('zh-CN');
    const parts = [reco.author + ' · 《' + reco.workName + '》 · 第 ' + reco.contentVersion + ' 版'];
    const reason = reco.dishReason || reco.storeReason;
    if (reason) parts.push(reason);
    parts.push(date);
    out.push(line('p', parts.join('，')));
  }
  return out;
}

function renderMerchants() {
  const matches = aggregation.merchants.filter(campusMatches);
  message.textContent = matches.length ? matches.length + ' 位同学推荐的商家' : '该校区暂无同学推荐的商家，可切换校区或调整关键词。';
  for (const place of matches) {
    const card = document.createElement('article');
    card.append(
      line('h2', place.name),
      line('small', place.authorCount + ' 位同学推荐'),
    );
    card.append(...renderRecommenders(place.recommenders));
    for (const dish of place.dishes) {
      card.append(line('p', '· ' + dish.name + ' · ' + dish.authorCount + ' 位推荐'));
    }
    works.append(card);
  }
}

function renderDishes() {
  const matches = aggregation.dishes.filter(campusMatches);
  message.textContent = matches.length ? matches.length + ' 位同学推荐的美食' : '该校区暂无同学推荐的美食，可切换校区或调整关键词。';
  for (const dish of matches) {
    const card = document.createElement('article');
    card.append(
      line('h2', dish.name),
      line('small', dish.parentName + ' · ' + dish.authorCount + ' 位同学推荐'),
    );
    card.append(...renderRecommenders(dish.recommenders));
    works.append(card);
  }
}

const locationKey = 'jinchi.catalog.location';

function updateCampuses() {
  options(campus, catalog.filter(w => w.school === school.value).map(w => w.campus), '请选择校区');
  campus.disabled = !school.value;
}

function restoreLocation() {
  let saved;
  try {
    saved = JSON.parse(localStorage.getItem(locationKey));
  } catch {
    // Storage may be unavailable or contain invalid JSON.
  }
  if (Array.from(school.options).some(option => option.value === saved?.school)) {
    school.value = saved.school;
  }
  updateCampuses();
  if (school.value && Array.from(campus.options).some(option => option.value === saved?.campus)) {
    campus.value = saved.campus;
  }
  render();
}

function changeLocation(event) {
  if (event.target === school) updateCampuses();
  try {
    localStorage.setItem(locationKey, JSON.stringify({ school: school.value, campus: campus.value }));
  } catch {
    // Filtering still works without storage.
  }
  render();
}

async function apiPost(path, payload, token) {
  const headers = { 'Content-Type': 'application/json' };
  if (token) headers.Authorization = 'Bearer ' + token;
  const response = await fetch('/v1/' + path, {
    method: 'POST',
    headers,
    body: JSON.stringify(payload),
    credentials: 'omit',
  });
  const body = await response.json().catch(() => ({}));
  if (!response.ok) {
    const err = new Error(body.error || 'unavailable');
    err.status = response.status;
    err.reason = body.error || 'unavailable';
    throw err;
  }
  return body;
}

async function load() {
  retry.hidden = true;
  message.textContent = '正在加载食单…';
  const controller = new AbortController();
  const timeout = setTimeout(() => controller.abort(), 12000);
  try {
    const response = await fetch('/v1/catalog', {
      method: 'POST', headers: { 'Content-Type': 'application/json' }, body: '{}',
      credentials: 'omit', signal: controller.signal
    });
    if (!response.ok) throw new Error();
    catalog = (await response.json()).works;
    try {
      const aggResponse = await fetch('/v1/catalog/aggregations', {
        method: 'POST', headers: { 'Content-Type': 'application/json' }, body: '{}',
        credentials: 'omit',
      });
      if (aggResponse.ok) aggregation = await aggResponse.json();
    } catch { aggregation = { merchants: [], dishes: [] }; }
    options(school, catalog.map(w => w.school), '请选择学校');
    if (!catalog.length) {
      message.textContent = '暂无已发布的食单，请稍后再来。';
      retry.hidden = false;
      return;
    }
    restoreLocation();
    document.querySelector('.filters').hidden = false;
  } catch {
    message.textContent = navigator.onLine ? '食单加载失败，请稍后重试。' : '当前离线，请联网后重试。';
    retry.hidden = false;
  } finally {
    clearTimeout(timeout);
  }
}

modeButtons.forEach(btn => btn.onclick = () => setMode(btn.dataset.mode));
reportKind.onchange = syncReportKind;
reportClose.onclick = () => { reportPanel.hidden = true; };

reportForm.onsubmit = async (event) => {
  event.preventDefault();
  if (!activeWork || reportKind.value !== 'stop_sharing') return;
  reportError.hidden = true;
  reportSubmit.disabled = true;
  try {
    const created = await apiPost('reports/submit', {
      workId: activeWork.id,
      entryId: reportMerchant.value,
      kind: 'stop_sharing',
      source: 'web',
      targetField: reportField.value,
      reporterName: reportName.value,
      reporterContact: reportContact.value,
      claim: reportClaim.value,
      evidence: reportEvidence.value,
    });
    renderStatus(reportResult, created, created.receiptToken);
    lookupId.value = created.id;
    lookupToken.value = created.receiptToken;
    renderStatus(lookupResult, created);
    supplementForm.hidden = false;
  } catch (err) {
    reportError.textContent = err.reason === 'correction_uses_author_feedback'
      ? '普通资料纠错不进入举报流程，请在今吃向食单作者反馈。'
      : '提交失败，请检查填写内容后重试。';
    reportError.hidden = false;
  } finally {
    reportSubmit.disabled = false;
  }
};

lookupForm.onsubmit = async (event) => {
  event.preventDefault();
  lookupError.hidden = true;
  try {
    const current = await apiPost('reports/status', { id: lookupId.value.trim() }, lookupToken.value.trim());
    renderStatus(lookupResult, current);
    supplementForm.hidden = !['submitted', 'needs_supplement'].includes(current.status);
  } catch (err) {
    lookupResult.hidden = true;
    supplementForm.hidden = true;
    lookupError.textContent = err.status === 401 || err.status === 403
      ? '受理编号或查询回执码无效，无法查看该举报。'
      : '查询失败，请稍后重试。';
    lookupError.hidden = false;
  }
};

supplementForm.onsubmit = async (event) => {
  event.preventDefault();
  supplementError.hidden = true;
  supplementSubmit.disabled = true;
  try {
    const updated = await apiPost(
      'reports/supplement',
      { id: lookupId.value.trim(), note: supplementNote.value },
      lookupToken.value.trim(),
    );
    supplementNote.value = '';
    renderStatus(lookupResult, updated);
    supplementForm.hidden = !['submitted', 'needs_supplement'].includes(updated.status);
  } catch (err) {
    supplementError.textContent = err.status === 409
      ? '当前状态已处理完毕，无法继续补充材料。'
      : '补充材料提交失败，请检查后重试。';
    supplementError.hidden = false;
  } finally {
    supplementSubmit.disabled = false;
  }
};

retry.onclick = load;
school.onchange = changeLocation;
campus.onchange = changeLocation;
load();
