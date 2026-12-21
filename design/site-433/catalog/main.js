const school = document.querySelector('#school');
const campus = document.querySelector('#campus');
const works = document.querySelector('#works');
const message = document.querySelector('[role=status]');
const retry = document.querySelector('button');
let catalog = [];

function options(select, values, prompt) {
  select.replaceChildren(new Option(prompt, ''));
  for (const name of new Set(values)) select.add(new Option(name, name));
}

function line(tag, text) {
  const node = document.createElement(tag);
  node.textContent = text;
  return node;
}

function render() {
  works.replaceChildren();
  const matches = catalog.filter(w => w.school === school.value && w.campus === campus.value);
  message.textContent = !school.value ? '请先选择学校' : !campus.value ? '请选择校区' :
    matches.length ? matches.length + ' 份清单 · 优先展示最近维护的清单' : '该校区暂无清单';
  for (const work of matches) {
    const card = document.createElement('article');
    const date = new Date(work.updated * 1000).toLocaleDateString('zh-CN');
    card.append(line('h2', work.name),
      line('small', work.author + ' · 第 ' + work.contentVersion + ' 版 · ' + date + ' 更新'),
      line('p', work.note || '暂无简介'),
      line('p', work.merchants.length + ' 家商家' + (work.contactMerchantCount ? '（' + work.contactMerchantCount + ' 家附联系方式）' : '') + ' · ' + (work.importCount || 0) + ' 次导入 · ' + work.merchants.map(m => m.name).join('、')));
    works.append(card);
  }
}

function changeSchool() {
  options(campus, catalog.filter(w => w.school === school.value).map(w => w.campus), '请选择校区');
  campus.disabled = !school.value;
  render();
}

async function load() {
  retry.hidden = true;
  message.textContent = '正在加载同校清单…';
  const controller = new AbortController();
  const timeout = setTimeout(() => controller.abort(), 12000);
  try {
    const response = await fetch('/v1/catalog', {
      method: 'POST', headers: {'Content-Type': 'application/json'}, body: '{}',
      credentials: 'omit', signal: controller.signal
    });
    if (!response.ok) throw new Error();
    catalog = (await response.json()).works;
    options(school, catalog.map(w => w.school), '请选择学校');
    if (!catalog.length) {
      message.textContent = '暂无已发布的同校清单，请稍后再来。';
      retry.hidden = false;
      return;
    }
    changeSchool();
    document.querySelector('.filters').hidden = false;
  } catch {
    message.textContent = navigator.onLine ? '清单加载失败，请稍后重试。' : '当前离线，请联网后重试。';
    retry.hidden = false;
  } finally {
    clearTimeout(timeout);
  }
}

retry.onclick = load;
school.onchange = changeSchool;
campus.onchange = render;
load();
