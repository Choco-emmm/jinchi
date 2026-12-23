(() => {
  const site = new URL('../', document.currentScript.src);
  const root = document.querySelector('#download');
  const entries = document.querySelectorAll('a.cta[href="#download"], a.cta[href="https://jinchi.choconote.cn/#download"]');
  entries.forEach(entry => entry.href = '#download');
  const button = root.querySelector('article > button');
  const retry = root.querySelector('.dl-state button');
  const fields = root.querySelectorAll('dd');
  const status = root.querySelector('[role=status]');
  const dialog = root.querySelector('dialog');
  const address = dialog.querySelector('input');
  const copy = dialog.querySelector('button');
  copy.onclick = async () => {
    try {
      await navigator.clipboard.writeText(address.value);
      copy.textContent = '已复制';
    } catch {
      address.select();
      copy.textContent = '请长按链接复制';
    }
  };
  const android = {29: '10', 30: '11', 31: '12', 32: '12L', 33: '13', 34: '14', 35: '15', 36: '16'};

  const positive = n => Number.isSafeInteger(n) && n > 0;
  async function load() {
    retry.hidden = true;
    status.textContent = '正在读取正式版信息…';
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), 10000);
    try {
      const response = await fetch(new URL('latest.json', site), {
        cache: 'no-cache', mode: 'same-origin', redirect: 'error', signal: controller.signal
      });
      if (!response.ok) throw Error();
      const data = await response.json();
      if (data.schemaVersion !== 1) throw Error();
      const latest = data.latest;
      if (latest === null || (typeof latest?.versionName === 'string' &&
          /^(?:0\.\d+\.\d+|\d+\.\d+\.\d+-[\w.-]+)$/.test(latest.versionName))) {
        status.textContent = '正式版尚未发布';
        retry.hidden = false;
        return;
      }
      showRelease(latest);
    } catch {
      status.textContent = '版本信息读取失败';
      retry.hidden = false;
    } finally {
      clearTimeout(timer);
    }
  }

  function showRelease(latest) {
    const {versionName, apkSizeBytes, minSdk, abis, sha256, apkUrl} = latest;
    if (typeof versionName !== 'string' || !/^[1-9]\d*\.(0|[1-9]\d*)\.(0|[1-9]\d*)$/.test(versionName) ||
        !positive(latest.versionCode) || apkUrl !== `apk/jinchi-v${versionName}.apk` || !positive(apkSizeBytes) ||
        !positive(minSdk) || typeof sha256 !== 'string' || !/^[a-f0-9]{64}$/i.test(sha256)) {
      throw Error();
    }
    fields[0].textContent = 'v' + versionName;
    fields[1].textContent = apkSizeBytes < 1048576 ? apkSizeBytes + ' B' :
      +(apkSizeBytes / 1048576).toFixed(2) + ' MiB';
    fields[2].textContent = android[minSdk] ? 'Android ' + android[minSdk] + '+' : 'Android API ' + minSdk + '+';
    fields[3].textContent = Array.isArray(abis) && abis.length &&
      abis.every(abi => typeof abi === 'string' && abi.trim()) ? abis.join(' / ') : '清单未注明';
    root.querySelector('code').textContent = sha256;
    root.querySelector('details').hidden = false;
    status.textContent = 'Android 版 · 可下载';
    button.disabled = false;
    const apk = new URL(apkUrl, site);
    apk.searchParams.set('src', 'web');
    function newDownloadId() {
      if (window.crypto && typeof window.crypto.randomUUID === 'function') return window.crypto.randomUUID();
      return Date.now().toString(36) + '-' + Math.random().toString(36).slice(2, 10);
    }
    function download(event) {
      event.preventDefault();
      if (/MicroMessenger|\bQQ\//i.test(navigator.userAgent)) {
        address.value = apk.href;
        copy.textContent = '复制链接';
        dialog.showModal();
        return;
      }
      const target = new URL(apk.href);
      target.searchParams.set('did', newDownloadId());
      const link = document.createElement('a');
      link.href = target.href;
      link.download = apk.pathname.split('/').pop();
      link.click();
    }
    button.onclick = download;
    entries.forEach(entry => entry.onclick = download);
  }
  retry.onclick = load;
  if (location.protocol === 'file:') status.textContent = '离线预览，请联网访问官网查看版本';
  else load();
})();
