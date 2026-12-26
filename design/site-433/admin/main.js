(() => {
  'use strict';

  const TOKEN_KEY = 'jinchi.admin.token';
  const STATUS_LABELS = {
    pending: '待审核',
    returned: '已退回',
    published: '已发布',
    removed: '已下架',
    submitted: '待核实',
    needs_supplement: '待补充材料',
    verified_ready: '旧状态：已核实待停用',
    disabled: '已停用',
    restored: '复核后已恢复',
    rejected: '已驳回',
    pending: '待处理',
    approved: '已批准恢复',
  };
  const APPEAL_STATUS_LABELS = { pending: '待处理', approved: '已批准恢复', rejected: '已驳回' };
  const SUPPLY_LABELS = {
    CAMPUS_GROUP_MEAL: '校园团餐',
    ONLINE_BAKERY: '线上烘焙',
    DELIVERY: '外卖',
    RETAIL_BRAND: '零售品牌',
  };
  const SLOT_LABELS = { BREAKFAST: '早餐', LUNCH: '午餐', DINNER: '晚餐' };
  const FIELD_LABELS = { wechatId: '微信号', phone: '电话', joinInstructions: '入群说明', qrBase64: '二维码' };
  const REPORT_FIELD_LABELS = { '': '不限 / 未说明', ...FIELD_LABELS };
  const REPORT_SOURCE_LABELS = { web: '官网', app: '今吃 App' };

  let installPrompt = null;

  const state = {
    token: '',
    remember: false,
    works: [],
    reports: [],
    restrictions: [],
    appeals: [],
    downloads: null,
    downloadDate: 'all',
    workFilter: 'all',
    reportFilter: '',
    tab: 'works',
    busy: false,
    loading: false,
  };

  const $ = (id) => document.getElementById(id);

  function make(tag, className, text) {
    const node = document.createElement(tag);
    if (className) node.className = className;
    if (text !== undefined && text !== null && text !== '') node.textContent = String(text);
    return node;
  }

  function button(label, className, handler) {
    const node = make('button', className || '', label);
    node.type = 'button';
    node.addEventListener('click', handler);
    return node;
  }

  function isNarrow() {
    return window.matchMedia('(max-width: 620px)').matches;
  }

  function makeCard() {
    return make('article', 'card' + (isNarrow() ? ' collapsed' : ''));
  }

  function makeCardHead(titleNode, statusNode, summaryText, card) {
    const head = make('div', 'card-head');
    const titleWrap = make('div');
    titleWrap.appendChild(titleNode);
    if (summaryText) titleWrap.appendChild(make('p', 'card-summary', summaryText));
    const side = make('div', 'card-head-side');
    if (statusNode) side.appendChild(statusNode);
    const toggle = button('展开核对', 'card-toggle secondary', () => {
      const collapsed = card.classList.toggle('collapsed');
      toggle.textContent = collapsed ? '展开核对' : '收起';
      toggle.setAttribute('aria-expanded', String(!collapsed));
    });
    toggle.setAttribute('aria-expanded', String(!card.classList.contains('collapsed')));
    side.appendChild(toggle);
    head.appendChild(titleWrap);
    head.appendChild(side);
    return head;
  }

  function row(label, value, className) {
    const wrap = make('div', 'detail-row' + (className ? ' ' + className : ''));
    if (label) {
      wrap.appendChild(make('span', 'detail-label', label + '：'));
      wrap.appendChild(document.createTextNode(value === undefined || value === null || value === '' ? '无' : String(value)));
    } else {
      wrap.textContent = value || '';
    }
    return wrap;
  }

  function formatTime(seconds) {
    if (!seconds) return '—';
    const date = new Date(Number(seconds) * 1000);
    return Number.isNaN(date.getTime()) ? '—' : date.toLocaleString('zh-CN', { hour12: false });
  }

  function formatMinute(value) {
    const n = Number(value || 0);
    const h = Math.floor(n / 60);
    const m = n % 60;
    return String(h).padStart(2, '0') + ':' + String(m).padStart(2, '0');
  }

  function shortRef(ref) {
    const value = String(ref || '');
    return value.length > 14 ? value.slice(0, 12) + '…' : value;
  }

  function imageDataUrl(raw) {
    if (!raw || typeof raw !== 'string') return '';
    const prefix = raw.startsWith('/9j/') ? 'data:image/jpeg;base64,'
      : raw.startsWith('iVBOR') ? 'data:image/png;base64,' : 'data:image/png;base64,';
    return prefix + raw;
  }

  function readStoredToken() {
    try {
      const remembered = window.localStorage.getItem(TOKEN_KEY);
      if (remembered) return { token: remembered, remember: true };
      const session = window.sessionStorage.getItem(TOKEN_KEY);
      if (session) return { token: session, remember: false };
    } catch (_) {
      // 浏览器禁用存储时仍可在当前页面内存中使用令牌。
    }
    return { token: '', remember: false };
  }

  function storeToken(token, remember) {
    try {
      window.sessionStorage.removeItem(TOKEN_KEY);
      window.localStorage.removeItem(TOKEN_KEY);
      if (remember) window.localStorage.setItem(TOKEN_KEY, token);
      else window.sessionStorage.setItem(TOKEN_KEY, token);
    } catch (_) {
      // 存储不可用时不持久化，令牌仅保留在当前页面内存。
    }
  }

  function clearStoredToken() {
    try {
      window.sessionStorage.removeItem(TOKEN_KEY);
      window.localStorage.removeItem(TOKEN_KEY);
    } catch (_) {
      // ignore
    }
  }

  async function adminPost(path, payload, token) {
    let response;
    try {
      response = await fetch('/v1/' + path, {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          'Authorization': 'Bearer ' + token,
        },
        body: JSON.stringify(payload || {}),
        credentials: 'omit',
        cache: 'no-store',
        referrerPolicy: 'no-referrer',
      });
    } catch (networkError) {
      const error = new Error('network');
      error.network = true;
      throw error;
    }
    let body = {};
    try {
      body = await response.json();
    } catch (_) {
      body = {};
    }
    if (!response.ok) {
      const error = new Error(body.error || ('http_' + response.status));
      error.status = response.status;
      error.reason = body.error || '';
      throw error;
    }
    return body;
  }

  function describeError(error) {
    if (!error) return '操作失败，请稍后重试。';
    if (error.network) return '无法连接审核服务，请检查网络后重试。';
    if (error.status === 403) return '管理员令牌无效，或云服务器尚未配置 CAMPUS_ADMIN_TOKEN。';
    if (error.status === 409) return '数据已变化或版本已过期，请刷新后重新核对。';
    if (error.status === 404) return '目标不存在或已下架，请刷新列表。';
    if (error.status === 400) return '提交内容不完整或不符合要求，请检查原因、后续建议和勾选项。';
    if (error.status === 503) return '审核服务暂不可用，请稍后重试。';
    return '操作失败，请稍后重试。';
  }

  function showGateError(message) {
    const node = $('gate-error');
    node.textContent = message || '';
    node.hidden = !message;
  }

  function showGlobalMessage(message) {
    const node = $('global-message');
    node.textContent = message || '';
    node.hidden = !message;
  }

  function updateSessionNote() {
    $('session-note').textContent = state.remember
      ? '令牌已保存在本机浏览器（记住令牌）。仅限可信设备使用；用完请清除本机令牌并退出。'
      : '令牌仅保存在当前标签页会话中，关闭标签页后自动清除。';
  }

  function setConsoleVisible(visible) {
    $('gate').hidden = visible;
    $('console').hidden = !visible;
  }

  async function loadAll(successMessage) {
    if (state.loading) return;
    state.loading = true;
    $('refresh-btn').disabled = true;
    try {
      const [works, reports, restrictionsData, downloads] = await Promise.all([
        adminPost('admin/works', {}, state.token),
        adminPost('admin/reports', {}, state.token),
        adminPost('admin/contact-restrictions', {}, state.token),
        adminPost('admin/download-stats', {}, state.token),
      ]);
      state.works = Array.isArray(works.works) ? works.works : [];
      state.reports = Array.isArray(reports.reports) ? reports.reports : [];
      state.restrictions = Array.isArray(restrictionsData.restrictions) ? restrictionsData.restrictions : [];
      state.appeals = Array.isArray(restrictionsData.appeals) ? restrictionsData.appeals : [];
      state.downloads = downloads || null;
      renderCounts();
      renderWorks();
      renderReports();
      renderRestrictions();
      renderDownloads();
      if (successMessage) showGlobalMessage(successMessage);
    } catch (error) {
      if (error.status === 403) {
        clearStoredToken();
        state.token = '';
        state.works = [];
        state.reports = [];
        state.restrictions = [];
        state.appeals = [];
        state.downloads = null;
        setConsoleVisible(false);
        showGateError(describeError(error));
      } else {
        showGlobalMessage(describeError(error));
      }
    } finally {
      state.loading = false;
      $('refresh-btn').disabled = false;
    }
  }

  async function connect(token, remember, fromStored) {
    const trimmed = String(token || '').trim();
    if (!trimmed) {
      showGateError('请输入管理员令牌。');
      return;
    }
    const submit = $('gate-submit');
    submit.disabled = true;
    submit.textContent = '正在验证令牌…';
    showGateError('');
    try {
      const [works, reports, restrictionsData, downloads] = await Promise.all([
        adminPost('admin/works', {}, trimmed),
        adminPost('admin/reports', {}, trimmed),
        adminPost('admin/contact-restrictions', {}, trimmed),
        adminPost('admin/download-stats', {}, trimmed),
      ]);
      state.token = trimmed;
      state.remember = Boolean(remember);
      storeToken(trimmed, state.remember);
      state.works = Array.isArray(works.works) ? works.works : [];
      state.reports = Array.isArray(reports.reports) ? reports.reports : [];
      state.restrictions = Array.isArray(restrictionsData.restrictions) ? restrictionsData.restrictions : [];
      state.appeals = Array.isArray(restrictionsData.appeals) ? restrictionsData.appeals : [];
      state.downloads = downloads || null;
      $('admin-token').value = '';
      $('remember-token').checked = state.remember;
      showGlobalMessage('');
      updateSessionNote();
      setConsoleVisible(true);
      renderCounts();
      renderWorks();
      renderReports();
      renderRestrictions();
      renderDownloads();
      if (state.tab !== 'works') switchTab(state.tab);
    } catch (error) {
      if (fromStored) clearStoredToken();
      showGateError(describeError(error));
    } finally {
      submit.disabled = false;
      submit.textContent = '验证并进入审核台';
    }
  }

  function renderCounts() {
    const pendingWorks = state.works.filter((work) => work.status === 'pending').length;
    const pendingReports = state.reports.filter((report) => report.status === 'submitted' || report.status === 'needs_supplement').length;
    const pendingAppeals = state.appeals.filter((appeal) => appeal.status === 'pending').length;
    const setCount = (id, tabId, count, label) => {
      const node = $(id);
      const tab = $(tabId);
      node.textContent = count ? String(count) : '';
      node.hidden = !count;
      tab.title = count ? (label + ' ' + count + ' 项待处理') : (label + '，暂无待处理');
    };
    setCount('works-count', 'tab-works', pendingWorks, '食单投稿');
    setCount('reports-count', 'tab-reports', pendingReports, '商家举报');
    setCount('restrictions-count', 'tab-restrictions', pendingAppeals, '作者复核');
  }

  function switchTab(tab) {
    state.tab = tab;
    ['works', 'reports', 'restrictions', 'downloads'].forEach((name) => {
      $('tab-' + name).setAttribute('aria-selected', tab === name ? 'true' : 'false');
      $(name + '-panel').hidden = tab !== name;
    });
  }

  function versionParts(version) {
    return String(version || '').split('.').map((part) => Number(part) || 0);
  }

  function compareVersionsDesc(a, b) {
    const left = versionParts(a.version);
    const right = versionParts(b.version);
    for (let i = 0; i < Math.max(left.length, right.length, 3); i += 1) {
      const diff = (right[i] || 0) - (left[i] || 0);
      if (diff) return diff;
    }
    return 0;
  }

  function renderDownloads() {
    const dateWrap = $('downloads-dates');
    const summary = $('downloads-summary');
    const chart = $('downloads-chart');
    const updated = $('downloads-updated');
    dateWrap.replaceChildren();
    summary.replaceChildren();
    chart.replaceChildren();
    const data = state.downloads;
    const totals = data && data.totals ? data.totals : { total: 0, web: 0, app: 0 };
    const versions = data && Array.isArray(data.versions) ? data.versions : [];
    const dates = data && Array.isArray(data.dates) ? data.dates : [];
    const hasData = Boolean(data && data.available && versions.length);
    if (state.downloadDate !== 'all' && !dates.some((day) => day.date === state.downloadDate)) {
      state.downloadDate = 'all';
    }
    const selectedDate = state.downloadDate;
    dateWrap.hidden = !hasData || !dates.length;
    if (!dateWrap.hidden) {
      const appendDateButton = (key, label, count) => {
        const button = make('button', 'date-chip' + (selectedDate === key ? ' active' : ''), label);
        button.type = 'button';
        button.dataset.date = key;
        button.setAttribute('aria-pressed', selectedDate === key ? 'true' : 'false');
        button.appendChild(make('span', '', String(Number(count) || 0)));
        button.addEventListener('click', () => {
          state.downloadDate = key;
          renderDownloads();
        });
        dateWrap.appendChild(button);
      };
      appendDateButton('all', '全部日期', totals.total);
      dates.forEach((day) => appendDateButton(day.date, day.date, day.total));
    }
    let scopeTotals = totals;
    let scopedVersions = versions;
    if (selectedDate !== 'all') {
      const day = dates.find((item) => item.date === selectedDate);
      scopeTotals = day ? { total: day.total, web: day.web, app: day.app } : { total: 0, web: 0, app: 0 };
      scopedVersions = versions.map((item) => {
        const dayCounts = (item.dates || []).find((entry) => entry.date === selectedDate);
        return dayCounts ? {
          version: item.version, web: dayCounts.web, app: dayCounts.app, total: dayCounts.total,
        } : null;
      }).filter(Boolean);
    }
    const statCard = (label, value, className) => {
      const card = make('div', 'stat-card' + (className ? ' ' + className : ''));
      card.appendChild(make('span', 'stat-label', label));
      card.appendChild(make('strong', 'stat-value', String(Number(value) || 0)));
      return card;
    };
    summary.appendChild(statCard('总下载', scopeTotals.total));
    summary.appendChild(statCard('网站下载', scopeTotals.web, 'stat-web'));
    summary.appendChild(statCard('App 下载', scopeTotals.app, 'stat-app'));
    if (!hasData || !scopedVersions.length) {
      chart.appendChild(make('p', 'empty', '暂无下载统计。新的下载会在下次日志采集后显示。'));
      updated.textContent = '';
      return;
    }
    const sorted = scopedVersions.slice().sort(compareVersionsDesc);
    const maxTotal = Math.max(...sorted.map((item) => Number(item.total) || 0), 1);
    const legend = make('div', 'download-legend');
    legend.appendChild(make('strong', 'download-scope', selectedDate === 'all' ? '全部日期' : selectedDate));
    const legendWeb = make('span', 'legend-item');
    legendWeb.appendChild(make('i', 'legend-dot bar-web'));
    legendWeb.appendChild(document.createTextNode(' 网站'));
    const legendApp = make('span', 'legend-item');
    legendApp.appendChild(make('i', 'legend-dot bar-app'));
    legendApp.appendChild(document.createTextNode(' App'));
    legend.appendChild(legendWeb);
    legend.appendChild(legendApp);
    chart.appendChild(legend);
    const rows = make('div', 'download-rows');
    sorted.forEach((item) => {
      const web = Number(item.web) || 0;
      const app = Number(item.app) || 0;
      const total = web + app;
      const row = make('div', 'download-row');
      row.dataset.version = item.version;
      const head = make('div', 'download-row-head');
      head.appendChild(make('strong', '', 'v' + item.version));
      head.appendChild(make('span', 'download-counts', '网站 ' + web + ' · App ' + app + ' · 合计 ' + total));
      row.appendChild(head);
      const bar = make('div', 'download-bar');
      bar.setAttribute('role', 'img');
      bar.setAttribute('aria-label', 'v' + item.version + '：网站 ' + web + ' 次，App ' + app + ' 次');
      const webBar = make('span', 'bar-web');
      webBar.style.width = (web / maxTotal * 100) + '%';
      const appBar = make('span', 'bar-app');
      appBar.style.width = (app / maxTotal * 100) + '%';
      bar.appendChild(webBar);
      bar.appendChild(appBar);
      row.appendChild(bar);
      rows.appendChild(row);
    });
    chart.appendChild(rows);
    const scopeLabel = selectedDate === 'all' ? '全部日期' : selectedDate;
    updated.textContent = data.updatedAt
      ? scopeLabel + ' · 采集更新于 ' + formatTime(data.updatedAt)
      : scopeLabel;
  }

  function setCardBusy(card, busy) {
    state.busy = busy;
    card.querySelectorAll('button, textarea, input, select').forEach((node) => {
      if (node.dataset.alwaysDisabled === 'true') return;
      if (busy) {
        node.dataset.wasDisabled = node.disabled ? '1' : '0';
        node.disabled = true;
      } else {
        node.disabled = node.dataset.wasDisabled === '1';
        delete node.dataset.wasDisabled;
      }
    });
  }

  function renderWorks() {
    const list = $('works-list');
    list.replaceChildren();
    const filter = state.workFilter;
    const filtered = state.works
      .filter((work) => filter === 'all' || work.status === filter)
      .slice()
      .sort((a, b) => {
        const pending = (x) => (x.status === 'pending' ? 0 : 1);
        return pending(a) - pending(b) || (Number(b.updated) || 0) - (Number(a.updated) || 0);
      });
    if (!filtered.length) {
      list.appendChild(make('p', 'empty', '当前筛选下没有作品。'));
      return;
    }
    filtered.forEach((work) => list.appendChild(renderWorkCard(work)));
  }

  function renderWorkCard(work) {
    const content = work.content || {};
    const card = makeCard();
    card.dataset.workId = work.id;
    const body = make('div', 'card-body');
    const merchants = Array.isArray(content.merchants) ? content.merchants : [];
    const entryIds = Array.isArray(work.entryIds) ? work.entryIds : [];
    const reviewItems = Array.isArray(work.contactReview) ? work.contactReview : [];
    const contactCount = merchants.reduce((total, merchant) => total + (Array.isArray(merchant.contacts) ? merchant.contacts.length : 0), 0);

    const subtitle = (work.status === 'pending' && Number(work.contentVersion) > 0)
      ? '待审修订（当前公开第 ' + work.contentVersion + ' 版）'
      : (STATUS_LABELS[work.status] || work.status);
    const badge = make('span', 'status ' + work.status, subtitle);
    const summary = [
      merchants.length + ' 家商家',
      contactCount + ' 条联系方式',
      reviewItems.length ? reviewItems.length + ' 条引用待核对' : '无需核对引用',
      formatTime(work.updated),
    ].join(' · ');
    card.appendChild(makeCardHead(make('h2', '', content.name || '未命名食单'), badge, summary, card));

    body.appendChild(make('p', 'meta', [
      content.school || '未填学校',
      content.campus || '未填校区',
      '作者署名 ' + (content.author || '无'),
      '第 ' + (work.contentVersion || 0) + ' 版',
      (work.importCount || 0) + ' 次导入',
      '更新 ' + formatTime(work.updated),
    ].join(' · ')));
    body.appendChild(make('p', 'meta', '作品 ID：' + work.id + ' · 审核令牌版本：' + (work.reviewToken || '').slice(0, 10) + '…'));
    if (work.status === 'returned' || work.status === 'removed') {
      body.appendChild(make('p', 'notice', (work.status === 'returned' ? '退回原因：' : '下架原因：') + (work.reason || '无')));
    }

    body.appendChild(row('简介', content.note || '暂无简介'));

    merchants.forEach((merchant, index) => {
      const box = make('div', 'merchant');
      box.appendChild(make('h3', '', '商家 ' + (index + 1) + '：' + (merchant.name || '未命名') + '（条目 ' + (entryIds[index] || '—') + '）'));
      box.appendChild(row('分类', SUPPLY_LABELS[merchant.supplyMode] || merchant.supplyMode || '无'));
      box.appendChild(row('别名', (merchant.aliases || []).join('、') || '无'));
      box.appendChild(row('群标签', (merchant.groups || []).join('、') || '无'));
      box.appendChild(row('规则备注', merchant.ruleNote || '无'));
      const rules = Array.isArray(merchant.bookingWindowRules) ? merchant.bookingWindowRules : [];
      if (rules.length) {
        rules.forEach((rule, ruleIndex) => {
          const days = [];
          if (Array.isArray(rule.weekDays) && rule.weekDays.length) days.push('周' + rule.weekDays.join(','));
          if (Array.isArray(rule.monthDays) && rule.monthDays.length) days.push('日' + rule.monthDays.join(','));
          box.appendChild(row('预订规则 ' + (ruleIndex + 1),
            (SLOT_LABELS[rule.slot] || rule.slot || '时段') + ' · ' +
            formatMinute(rule.openMinuteOfDay) + ' 开 · ' + formatMinute(rule.cutoffMinuteOfDay) + ' 截 · ' +
            formatMinute(rule.pickupMinuteOfDay) + ' 取 · ' + (rule.repeat || 'DAILY') + (days.length ? ' ' + days.join(' ') : '') +
            (rule.openDayOffset ? ' · 开日前 ' + rule.openDayOffset : '') + (rule.cutoffDayOffset ? ' · 截前 ' + rule.cutoffDayOffset : '')));
        });
      } else {
        box.appendChild(row('预订规则', '无'));
      }
      box.appendChild(row('取餐点', (merchant.pickupPoints || []).join('、') || '无'));
      const templates = Array.isArray(merchant.groupTemplates) ? merchant.groupTemplates : [];
      if (templates.length) {
        templates.forEach((template, templateIndex) => {
          box.appendChild(row('群模板 ' + (templateIndex + 1),
            (template.referenceName || '未命名') +
            ' · @所有人 ' + (template.triggerAtAll ? '是' : '否') +
            ' · 附件 ' + ((template.triggerAttachments || []).join('、') || '无') +
            ' · 打开词 ' + ((template.triggerKeywords || []).join('、') || '无') +
            ' · 开团 ' + ((template.open || []).join('、') || '无') +
            ' · 截单 ' + ((template.stop || []).join('、') || '无') +
            ' · 屏蔽 ' + ((template.block || []).join('、') || '无')));
        });
      }
      const contacts = Array.isArray(merchant.contacts) ? merchant.contacts : [];
      if (contacts.length) {
        contacts.forEach((contact, contactIndex) => {
          const contactBox = make('div', 'contact');
          contactBox.appendChild(make('strong', '', '联系方式 ' + (contactIndex + 1)));
          if (contact.wechatId) contactBox.appendChild(row('微信号', contact.wechatId));
          if (contact.phone) contactBox.appendChild(row('电话', contact.phone));
          if (contact.joinInstructions) contactBox.appendChild(row('入群说明', contact.joinInstructions));
          if (contact.qrBase64) {
            contactBox.appendChild(row('二维码', '已附带（请人工核对内容）'));
            const img = make('img', 'qr-preview');
            img.alt = '联系方式二维码预览';
            img.src = imageDataUrl(contact.qrBase64);
            contactBox.appendChild(img);
          }
          box.appendChild(contactBox);
        });
      } else {
        box.appendChild(row('联系方式', '无'));
      }
      body.appendChild(box);
    });

    body.appendChild(make('h3', '', '联系方式引用核对（' + reviewItems.length + ' 条）'));
    if (!reviewItems.length) {
      body.appendChild(make('p', 'muted small', '本稿没有附带联系方式。'));
    } else {
      reviewItems.forEach((item, index) => {
        const contactBox = make('div', 'contact');
        contactBox.appendChild(make('strong', '', '核对项 ' + (index + 1) + ' · 联系人 ' + (Number(item.index) + 1) + ' · 条目 ' + (item.entryId || '')));
        Object.entries(item.refs || {}).forEach(([field, ref]) => {
          const line = make('div', 'detail-row');
          line.appendChild(make('span', 'detail-label', (FIELD_LABELS[field] || field) + '引用：'));
          const code = make('code', 'ref', shortRef(ref));
          code.title = String(ref || '');
          line.appendChild(code);
          contactBox.appendChild(line);
        });
        body.appendChild(contactBox);
      });
    }

    const status = work.status;
    if (status === 'pending' || (status !== 'removed' && status !== 'pending')) {
      const actionBox = make('div', 'action-box');
      const errorNode = make('p', 'error');
      errorNode.hidden = true;
      const showError = (message) => { errorNode.textContent = message; errorNode.hidden = !message; };

      let pendingReasonInput = null;
      if (status === 'pending') {
        let contactConfirmed = reviewItems.length === 0;
        if (reviewItems.length) {
          const confirmWrap = make('label', 'check');
          const confirm = make('input');
          confirm.type = 'checkbox';
          confirm.dataset.role = 'work-contact-confirm';
          confirm.addEventListener('change', () => {
            contactConfirmed = confirm.checked;
            approveBtn.disabled = !contactConfirmed && !state.busy;
          });
          confirmWrap.appendChild(confirm);
          confirmWrap.appendChild(document.createTextNode(' 我已逐项核对以上 ' + reviewItems.length + ' 条联系方式及自由文本，确认没有不应公开的隐私或联系方式。'));
          actionBox.appendChild(confirmWrap);
        }

        const grid = make('div', 'action-grid');
        const reasonLabel = make('label', '', '处理原因（退回 / 下架必填，最多 500 字）');
        const reasonInput = make('textarea');
        reasonInput.dataset.role = 'work-reason';
        reasonInput.maxLength = 500;
        reasonLabel.appendChild(reasonInput);
        pendingReasonInput = reasonInput;
        grid.appendChild(reasonLabel);

        const nextLabel = make('label', '', '给作者的修改建议（退回时建议填写）');
        const nextInput = make('textarea');
        nextInput.dataset.role = 'work-next';
        nextInput.maxLength = 500;
        nextLabel.appendChild(nextInput);
        grid.appendChild(nextLabel);
        actionBox.appendChild(grid);

        const actions = make('div', 'actions');
        const approveBtn = button('通过并发布', '', async () => {
          if (state.busy) return;
          if (!contactConfirmed) {
            showError('请先勾选已逐项核对全部联系方式。');
            return;
          }
          showError('');
          setCardBusy(card, true);
          try {
            const result = await adminPost('admin/review', {
              id: work.id,
              entryIds: work.entryIds,
              reviewToken: work.reviewToken,
              action: 'approve',
              reviewedContacts: reviewItems,
            }, state.token);
            await loadAll('已通过《' + (content.name || '未命名食单') + '》，当前发布第 ' + (result.contentVersion || '') + ' 版。');
          } catch (error) {
            showError(describeError(error));
            if (error.status === 409) await loadAll('作品已变化，已刷新列表，请重新核对。');
          } finally {
            setCardBusy(card, false);
          }
        });
        approveBtn.dataset.alwaysDisabled = reviewItems.length ? 'true' : 'false';
        if (reviewItems.length) approveBtn.disabled = true;
        actions.appendChild(approveBtn);

        const returnBtn = button('退回修改', 'secondary', async () => {
          if (state.busy) return;
          const reason = reasonInput.value.trim();
          if (!reason) {
            showError('退回必须填写处理原因。');
            reasonInput.focus();
            return;
          }
          showError('');
          setCardBusy(card, true);
          try {
            await adminPost('admin/review', {
              id: work.id,
              entryIds: work.entryIds,
              reviewToken: work.reviewToken,
              action: 'return',
              reason,
            }, state.token);
            await loadAll('已退回《' + (content.name || '未命名食单') + '》，作者可修改后重新投稿。');
          } catch (error) {
            showError(describeError(error));
            if (error.status === 409) await loadAll('作品已变化，已刷新列表，请重新核对。');
          } finally {
            setCardBusy(card, false);
          }
        });
        actions.appendChild(returnBtn);
        actionBox.appendChild(actions);
      }

      if (status !== 'removed') {
        if (status !== 'pending') {
          const grid = make('div', 'action-grid');
          const reasonLabel = make('label', '', '下架原因（必填，最多 500 字）');
          const reasonInput = make('textarea');
          reasonInput.dataset.role = 'work-reason';
          reasonInput.maxLength = 500;
          reasonLabel.appendChild(reasonInput);
          grid.appendChild(reasonLabel);
          actionBox.appendChild(grid);
          const actions = make('div', 'actions');
          const removeBtn = button('确认下架并停止公开', 'danger', async () => {
            if (state.busy) return;
            const reason = reasonInput.value.trim();
            if (!reason) {
              showError('下架必须填写处理原因。');
              reasonInput.focus();
              return;
            }
            showError('');
            setCardBusy(card, true);
            try {
              await adminPost('admin/review', {
                id: work.id,
                entryIds: work.entryIds,
                reviewToken: work.reviewToken,
                action: 'remove',
                reason,
              }, state.token);
              await loadAll('已下架《' + (content.name || '未命名食单') + '》。');
            } catch (error) {
              showError(describeError(error));
              if (error.status === 409) await loadAll('作品已变化，已刷新列表，请重新核对。');
            } finally {
              setCardBusy(card, false);
            }
          });
          actions.appendChild(removeBtn);
          actionBox.appendChild(actions);
        } else {
          const actions = actionBox.querySelector('.actions');
          const removeBtn = button('下架此作品', 'danger', async () => {
            if (state.busy) return;
            const reason = pendingReasonInput ? pendingReasonInput.value.trim() : '';
            if (!reason) {
              showError('下架必须填写处理原因。');
              if (pendingReasonInput) pendingReasonInput.focus();
              return;
            }
            showError('');
            setCardBusy(card, true);
            try {
              await adminPost('admin/review', {
                id: work.id,
                entryIds: work.entryIds,
                reviewToken: work.reviewToken,
                action: 'remove',
                reason,
              }, state.token);
              await loadAll('已下架《' + (content.name || '未命名食单') + '》。');
            } catch (error) {
              showError(describeError(error));
              if (error.status === 409) await loadAll('作品已变化，已刷新列表，请重新核对。');
            } finally {
              setCardBusy(card, false);
            }
          });
          actions.appendChild(removeBtn);
        }
      }
      actionBox.appendChild(errorNode);
      body.appendChild(actionBox);
    }
    card.appendChild(body);
    return card;
  }

  function flattenReportContacts(report) {
    const items = [];
    const contacts = Array.isArray(report.merchantContacts) ? report.merchantContacts : [];
    contacts.forEach((contact) => {
      Object.entries(contact.refs || {}).forEach(([field, ref]) => {
        items.push({ index: Number(contact.index), field, ref });
      });
    });
    return items;
  }

  function shareReportPanel() {
    const section = make('section', 'card');
    const list = make('div');
    const load = async () => {
      const token = state.token;
      list.replaceChildren(make('p', 'muted', '正在核对…'));
      try {
        const result = await adminPost('admin/share-reports', {}, token);
        if (token !== state.token || !section.isConnected) return;
        list.replaceChildren();
        if (!result.reports.length) list.append(make('p', 'muted', '暂无待处理的分享举报。'));
        for (const row of result.reports) {
          const item = make('article', 'card');
          const appeal = row.state === 'appealed';
          item.append(make('h3', '', (appeal ? '分享复核' : '分享举报') + ' · …' + row.code.slice(-4)),
            make('p', '', row.complaint));
          if (appeal) item.append(make('p', '', '原处理理由 · ' + row.reason), make('p', '', '复核申请 · ' + row.appeal));
          const options = make('select');
          const choices = appeal ? [['upheld','维持原处理'],['restored','恢复']] :
            [['reject','驳回举报'], ['block','停用整条分享'],
              ...row.contacts.map(c => ['disable', '停用 · ' + c.shop + ' · ' + c.value, c])];
          choices.forEach((choice, i) => options.add(new Option(choice[1], i)));
          options.setAttribute('aria-label', '处理方式');
          const reason = make('textarea');
          reason.maxLength = 500;
          reason.placeholder = '处理理由，分享者可见，请勿包含举报人资料';
          const error = make('p', 'muted');
          const submit = button('确认处理', 'primary', async () => {
            const [action, label, field] = choices[options.selectedIndex];
            if (!reason.value.trim()) { error.textContent = '请填写理由'; return; }
            if (!window.confirm('确认' + label + '？')) return;
            submit.disabled = true;
            try {
              await adminPost('admin/share-reports/review', {
                id: row.id, state: row.state, action, reason: reason.value.trim(),
                ...(field ? {field:field.field, ref:field.ref} : {})
              }, token);
              if (token === state.token) await load();
            } catch (e) { error.textContent = describeError(e); submit.disabled = false; }
          });
          item.append(options, reason, submit, error);
          list.append(item);
        }
      } catch (e) { list.replaceChildren(make('p', 'muted', describeError(e))); }
    };
    section.append(button('查看分享码举报与复核', 'secondary', load), list);
    return section;
  }

  function renderReports() {
    const list = $('reports-list');
    list.replaceChildren(shareReportPanel());
    const filter = state.reportFilter;
    const filtered = state.reports
      .filter((report) => !filter || report.status === filter)
      .slice()
      .sort((a, b) => (Number(b.updated) || 0) - (Number(a.updated) || 0));
    if (!filtered.length) {
      list.appendChild(make('p', 'empty', '当前筛选下没有举报。'));
      return;
    }
    filtered.forEach((report) => list.appendChild(renderReportCard(report)));
  }

  function renderReportCard(report) {
    const card = makeCard();
    card.dataset.reportId = report.id;
    const body = make('div', 'card-body');
    const badge = make('span', 'status ' + report.status, STATUS_LABELS[report.status] || report.status);
    const summary = [
      REPORT_FIELD_LABELS[report.targetField] || report.targetField || '未限定联系方式',
      (report.school || report.campus || '未填学校校区'),
      formatTime(report.updated),
    ].join(' · ');
    card.appendChild(makeCardHead(make('h2', '', (report.merchantName || '未知商家') + ' · ' + (report.workName || '未知食单')), badge, summary, card));

    body.appendChild(make('p', 'meta', [
      (report.school || '') + ' ' + (report.campus || ''),
      '条目 ' + (report.entryId || '—'),
      '作品第 ' + (report.workVersion || 0) + ' 版',
      '来源 ' + (REPORT_SOURCE_LABELS[report.source] || report.source || '—'),
      '受理号 ' + report.id,
      '更新 ' + formatTime(report.updated),
    ].filter(Boolean).join(' · ')));
    body.appendChild(row('涉事联系方式类型', REPORT_FIELD_LABELS[report.targetField] || report.targetField || '不限 / 未说明'));
    body.appendChild(row('举报人称呼（仅管理员可见）', report.reporterName || '无'));
    body.appendChild(row('举报人联系方式（仅管理员可见）', report.reporterContact || '无'));
    body.appendChild(row('停止分享说明', report.claim || '无'));
    body.appendChild(row('举证说明', report.evidence || '无'));

    const evidenceImages = Array.isArray(report.evidenceImages) ? report.evidenceImages : [];
    if (evidenceImages.length) {
      body.appendChild(make('h3', '', '举证图片（' + evidenceImages.length + ' 张，仅管理员可见）'));
      evidenceImages.forEach((raw, index) => {
        const img = make('img', 'evidence-img');
        img.alt = '举报举证图片 ' + (index + 1);
        img.src = imageDataUrl(raw);
        body.appendChild(img);
      });
    }

    const supplements = Array.isArray(report.supplements) ? report.supplements : [];
    if (supplements.length) {
      body.appendChild(make('h3', '', '举报人补充材料（' + supplements.length + ' 次）'));
      supplements.forEach((supplement, index) => {
        body.appendChild(row('补充 ' + (index + 1), (supplement.note || '无说明') + ' · ' + (supplement.imageCount || 0) + ' 张图片 · ' + formatTime(supplement.created)));
      });
    }

    const contacts = Array.isArray(report.merchantContacts) ? report.merchantContacts : [];
    body.appendChild(make('h3', '', '该条目当前公开版联系方式（仅管理员可见）'));
    if (!contacts.length) {
      body.appendChild(make('p', 'muted small', '当前条目没有可核实的联系方式引用。'));
    } else {
      contacts.forEach((contact) => {
        const box = make('div', 'contact');
        box.appendChild(make('strong', '', '联系人 ' + (Number(contact.index) + 1)));
        if (contact.wechatId) box.appendChild(row('微信号', contact.wechatId));
        if (contact.phone) box.appendChild(row('电话', contact.phone));
        if (contact.joinInstructions) box.appendChild(row('入群说明', contact.joinInstructions));
        if (contact.qrBase64) box.appendChild(row('二维码', '已附带'));
        Object.entries(contact.refs || {}).forEach(([field, ref]) => {
          const line = make('div', 'detail-row');
          line.appendChild(make('span', 'detail-label', (FIELD_LABELS[field] || field) + '引用：'));
          const code = make('code', 'ref', shortRef(ref));
          code.title = String(ref || '');
          line.appendChild(code);
          box.appendChild(line);
        });
        body.appendChild(box);
      });
    }

    if (report.verifiedContacts && report.verifiedContacts.length) {
      body.appendChild(make('h3', '', '已核实涉事项'));
      report.verifiedContacts.forEach((item) => {
        body.appendChild(row('', '联系人 ' + (Number(item.index) + 1) + ' · ' + (FIELD_LABELS[item.field] || item.field) + ' · ' + shortRef(item.ref)));
      });
    }
    if (report.reason) body.appendChild(row('最近处理理由', report.reason));
    if (report.nextStep) body.appendChild(row('后续建议', report.nextStep));

    if (report.status === 'submitted' || report.status === 'needs_supplement') {
      const actionBox = make('div', 'action-box');
      const errorNode = make('p', 'error');
      errorNode.hidden = true;
      const showError = (message) => { errorNode.textContent = message; errorNode.hidden = !message; };

      const grid = make('div', 'action-grid');
      const reasonLabel = make('label', '', '处理理由（举报人可见，必填，最多 500 字）');
      const reasonInput = make('textarea');
      reasonInput.dataset.role = 'report-reason';
      reasonInput.maxLength = 500;
      reasonLabel.appendChild(reasonInput);
      grid.appendChild(reasonLabel);

      const nextLabel = make('label', '', '后续建议 / 修改途径（必填，最多 500 字）');
      const nextInput = make('textarea');
      nextInput.dataset.role = 'report-next';
      nextInput.maxLength = 500;
      nextLabel.appendChild(nextInput);
      grid.appendChild(nextLabel);
      actionBox.appendChild(grid);

      const contactItems = flattenReportContacts(report);
      const selectedChecks = [];
      if (contactItems.length) {
        const checks = make('div', 'checks');
        checks.appendChild(make('strong', '', '选择要核实的涉事项（至少勾选 1 项，只为选中的具体联系方式字段记录引用）'));
        contactItems.forEach((item) => {
          const label = make('label', 'check');
          const input = make('input');
          input.type = 'checkbox';
          input.dataset.role = 'report-contact-item';
          input.dataset.index = String(item.index);
          input.dataset.field = item.field;
          input.dataset.ref = item.ref;
          if (report.targetField && report.targetField === item.field) input.checked = true;
          label.appendChild(input);
          label.appendChild(document.createTextNode(' 联系人 ' + (item.index + 1) + ' · ' + (FIELD_LABELS[item.field] || item.field) + ' · ' + shortRef(item.ref)));
          checks.appendChild(label);
          selectedChecks.push({ input, item });
        });
        actionBox.appendChild(checks);
      } else {
        actionBox.appendChild(make('p', 'muted small', '没有可核实的联系方式引用，不能执行“核实并进入待停用”。'));
      }

      const actions = make('div', 'actions');
      async function submitReview(action, payload, successMessage, triggerButton) {
        if (state.busy) return;
        const reason = reasonInput.value.trim();
        const nextStep = nextInput.value.trim();
        if (!reason) {
          showError('请填写处理理由。');
          reasonInput.focus();
          return;
        }
        if (!nextStep) {
          showError('请填写后续建议或修改途径。');
          nextInput.focus();
          return;
        }
        showError('');
        setCardBusy(card, true);
        try {
          await adminPost('admin/reports/review', {
            id: report.id,
            reviewToken: report.reviewToken,
            action,
            reason,
            nextStep,
            ...payload,
          }, state.token);
          await loadAll(successMessage);
        } catch (error) {
          showError(describeError(error));
          if (error.status === 409) await loadAll('举报状态已变化，已刷新列表，请重新核对。');
        } finally {
          setCardBusy(card, false);
        }
      }

      if (report.status === 'submitted') {
        actions.appendChild(button('要求举报人补件', 'secondary', () => {
          submitReview('request_supplement', {}, '已要求举报人补充材料。');
        }));
      }
      actions.appendChild(button('驳回举报', 'danger', () => {
        submitReview('reject', {}, '已驳回该举报并通知举报人查看理由。');
      }));
      if (contactItems.length) {
        const verifyBtn = button('核实并立即停用', '', () => {
          const verifiedContacts = selectedChecks
            .filter(({ input }) => input.checked)
            .map(({ item }) => ({ index: item.index, field: item.field, ref: item.ref }));
          if (!verifiedContacts.length) {
            showError('核实通过前请至少勾选一项具体联系方式引用。');
            return;
          }
          submitReview('verify_disable', { verifiedContacts }, '已立即停用所选联系方式，并通知受影响作者查看处理理由与后续建议。');
        });
        actions.appendChild(verifyBtn);
      }
      actionBox.appendChild(actions);
      actionBox.appendChild(errorNode);
      body.appendChild(actionBox);
    }
    card.appendChild(body);
    return card;
  }

  function renderRestrictions() {
    const list = $('restrictions-list');
    list.replaceChildren();
    const restrictions = state.restrictions.slice()
      .sort((a, b) => (Number(b.updated) || 0) - (Number(a.updated) || 0));
    if (!restrictions.length) {
      list.appendChild(make('p', 'empty', '当前没有停用中的联系方式。'));
    } else {
      restrictions.forEach((item) => {
        const card = make('article', 'card');
        card.dataset.restrictionField = item.field || '';
        const head = make('div', 'card-head');
        head.appendChild(make('h2', '', (FIELD_LABELS[item.field] || item.field) + ' · ' + (item.maskedValue || '已脱敏')));
        head.appendChild(make('span', 'status disabled', '已停用'));
        card.appendChild(head);
        card.appendChild(make('p', 'meta', [
          '引用 ' + shortRef(item.ref),
          '来源举报 ' + (item.reportId || '—'),
          '更新 ' + formatTime(item.updated),
        ].join(' · ')));
        card.appendChild(row('停用处理理由（仅管理员可见）', item.reason || '无'));
        card.appendChild(row('给作者的后续建议', item.nextStep || '无'));
        list.appendChild(card);
      });
    }

    const appealsBox = $('appeals-list');
    appealsBox.replaceChildren();
    const appeals = state.appeals.slice()
      .sort((a, b) => (Number(b.updated) || 0) - (Number(a.updated) || 0));
    if (!appeals.length) {
      appealsBox.appendChild(make('p', 'empty', '当前没有作者复核申请。'));
      return;
    }
    appeals.forEach((appeal) => {
      const card = makeCard();
      card.dataset.appealId = appeal.id || '';
      const body = make('div', 'card-body');
      const badge = make('span', 'status ' + appeal.status,
        APPEAL_STATUS_LABELS[appeal.status] || STATUS_LABELS[appeal.status] || appeal.status);
      const summary = [
        (FIELD_LABELS[appeal.field] || appeal.field) + ' ' + (appeal.maskedValue || '已脱敏'),
        appeal.authorNickname ? '作者 ' + appeal.authorNickname : '',
        '申请 ' + formatTime(appeal.created),
      ].filter(Boolean).join(' · ');
      card.appendChild(makeCardHead(make('h2', '', (appeal.merchantName || '未知商家') + ' · ' + (appeal.workName || '未知食单')), badge, summary, card));
      body.appendChild(make('p', 'meta', [
        '作者 ' + (appeal.authorNickname || '—'),
        '条目 ' + (appeal.entryId || '—'),
        '联系方式 ' + (FIELD_LABELS[appeal.field] || appeal.field) + ' ' + (appeal.maskedValue || '已脱敏'),
        '申请 ' + formatTime(appeal.created),
        '更新 ' + formatTime(appeal.updated),
      ].join(' · ')));
      body.appendChild(row('作者申请说明', appeal.message || '无'));
      if (appeal.resolution) body.appendChild(row('管理员处理说明', appeal.resolution));

      if (appeal.status === 'pending') {
        const actionBox = make('div', 'action-box');
        const errorNode = make('p', 'error');
        errorNode.hidden = true;
        const showError = (message) => { errorNode.textContent = message; errorNode.hidden = !message; };
        const label = make('label', '', '复核处理说明（必填，最多 500 字，将告知作者）');
        const input = make('textarea');
        input.dataset.role = 'appeal-resolution';
        input.maxLength = 500;
        label.appendChild(input);
        actionBox.appendChild(label);
        const actions = make('div', 'actions');
        async function submitAppeal(action, successMessage) {
          if (state.busy) return;
          const resolution = input.value.trim();
          if (!resolution) {
            showError('请填写复核处理说明。');
            input.focus();
            return;
          }
          showError('');
          setCardBusy(card, true);
          try {
            await adminPost('admin/contact-appeals/review', {
              id: appeal.id,
              action,
              resolution,
            }, state.token);
            await loadAll(successMessage);
          } catch (error) {
            showError(describeError(error));
            if (error.status === 409) await loadAll('复核申请状态已变化，已刷新列表，请重新核对。');
          } finally {
            setCardBusy(card, false);
          }
        }
        actions.appendChild(button('批准恢复在线分发', '', () => {
          submitAppeal('approve', '已批准复核，该联系方式已恢复在线分发。');
        }));
        actions.appendChild(button('驳回，维持停用', 'danger', () => {
          submitAppeal('reject', '已驳回复核申请，该联系方式继续保持停用。');
        }));
        actionBox.appendChild(actions);
        actionBox.appendChild(errorNode);
        body.appendChild(actionBox);
      }
      card.appendChild(body);
      appealsBox.appendChild(card);
    });
  }

  function setupPwa() {
    if ('serviceWorker' in navigator) {
      const register = () => {
        navigator.serviceWorker.register('./sw.js', { scope: './' }).catch(() => {});
      };
      if (document.readyState === 'complete') register();
      else window.addEventListener('load', register);
    }
    const installBtn = $('install-btn');
    if (!installBtn) return;
    window.addEventListener('beforeinstallprompt', (event) => {
      event.preventDefault();
      installPrompt = event;
      installBtn.hidden = false;
    });
    installBtn.addEventListener('click', async () => {
      if (!installPrompt) return;
      installBtn.hidden = true;
      installPrompt.prompt();
      try {
        await installPrompt.userChoice;
      } catch (_) {
        // Ignore a cancelled native install prompt.
      }
      installPrompt = null;
    });
    window.addEventListener('appinstalled', () => {
      installPrompt = null;
      installBtn.hidden = true;
    });
  }

  function bindEvents() {
    $('gate-form').addEventListener('submit', (event) => {
      event.preventDefault();
      connect($('admin-token').value, $('remember-token').checked, false);
    });
    $('refresh-btn').addEventListener('click', () => loadAll('审核数据已刷新。'));
    $('forget-btn').addEventListener('click', () => {
      clearStoredToken();
      state.token = '';
      state.remember = false;
      state.works = [];
      state.reports = [];
      state.restrictions = [];
      state.appeals = [];
      state.downloads = null;
      state.downloadDate = 'all';
      state.busy = false;
      $('works-list').replaceChildren();
      $('reports-list').replaceChildren();
      $('restrictions-list').replaceChildren();
      $('appeals-list').replaceChildren();
      $('downloads-dates').replaceChildren();
      $('downloads-summary').replaceChildren();
      $('downloads-chart').replaceChildren();
      $('downloads-updated').textContent = '';
      $('admin-token').value = '';
      $('remember-token').checked = false;
      showGlobalMessage('');
      showGateError('');
      setConsoleVisible(false);
      $('admin-token').focus();
    });
    $('tab-works').addEventListener('click', () => switchTab('works'));
    $('tab-reports').addEventListener('click', () => switchTab('reports'));
    $('tab-restrictions').addEventListener('click', () => switchTab('restrictions'));
    $('tab-downloads').addEventListener('click', () => switchTab('downloads'));
    $('work-filter').addEventListener('change', (event) => {
      state.workFilter = event.target.value;
      renderWorks();
    });
    $('report-filter').addEventListener('change', (event) => {
      state.reportFilter = event.target.value;
      renderReports();
    });
  }

  document.addEventListener('DOMContentLoaded', () => {
    bindEvents();
    setupPwa();
    const stored = readStoredToken();
    if (stored.token) {
      $('remember-token').checked = stored.remember;
      connect(stored.token, stored.remember, true);
    }
  });
})();