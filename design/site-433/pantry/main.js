(() => {
  const root = document.querySelector('#pantry');
  const wall = root.querySelector('[role="group"]');
  const base = document.currentScript.src;
  // Use the same URLs as the cover and deck on the assembled page.
  const shared = document.querySelector('#intro') ? {
    b10: '../assets/food_b10_croissant.webp',
    b03_blueberry: '../trial/assets/food_b03_blueberry.webp',
    b07: '../trial/assets/food_b07_pretzel_bun.webp',
    d04: '../trial/assets/food_d04_yogurt.webp',
    d06: '../trial/assets/food_d06_tart.webp',
    d07: '../trial/assets/food_d07_pudding.webp',
  } : {};
  const art = id => new URL(shared[id] || 'art/' + id + '.webp', base);
  const sample = [
    ['b10', '黄油可颂', 2, 3, 1],
    ['d06', '酥皮蛋挞', 1, 2, 0],
    ['c12', '糯米粽', 2, 60, 24],
    ['b02_rice', '草莓米堡', 1, 7, 4],
    ['c01', '糯米烧卖', 2, 90, 32],
    ['b07', '碱水面包', 1, 7, 5],
    ['d04', '酸奶', 2, 15, 2],
    ['c03_pumpkin', '南瓜馒头', 1, 30, 16],
    ['b15', '肉桂卷', 1, 7, 4],
    ['c04', '水饺', 2, 90, 51],
    ['b09_matcha', '抹茶盐卷', 1, 7, 3],
    ['d07', '布丁', 1, 10, 6],
  ];

  const dialog = root.querySelector('dialog');
  const photo = root.querySelector('.photo');
  root.querySelector('.preview').onclick = () => {
    photo.querySelector('img').src = new URL('art/pantry.png', base);
    photo.showModal();
  };
  root.querySelector('.order img').src = art('b03_blueberry');
  const reset = root.querySelector('.tools button');
  const eat = dialog.querySelector('.eat');
  let stock, bagels;
  const action = root.querySelector('.order button');
  const message = root.querySelector('.order strong');
  function startOrder() {
    bagels = null;
    message.textContent = '在途 · 到货前不计入现货';
    action.textContent = '确认收货';
    action.disabled = false;
    action.onclick = () => {
      message.textContent = '已收货 · 待核对，尚未入库';
      action.textContent = '核对并入库';
      action.onclick = () => {
        bagels = ['b03_blueberry', '蓝莓贝果', 2, 7, 7];
        stock.push(bagels);
        render();
        action.textContent = '已完成 ✓';
        action.disabled = true;
        wall.lastElementChild.focus();
      };
    };
  }
  reset.onclick = () => {
    startOrder();
    stock = sample.map(row => [...row]);
    render();
  };
  function render() {
    if (bagels) {
      message.textContent = bagels[2] ? `已入库 · 贝果还剩 ${bagels[2]} 份` : '已入库 · 贝果已吃完';
    }
    root.querySelector('[role="status"]').textContent =
      `现货 ${stock.length} 种 · ${stock.reduce((sum, row) => sum + row[2], 0)} 份`;
    wall.nextElementSibling.hidden = stock.length > 0;
    wall.replaceChildren(...stock.map(([id, name, count, life, days], index) => {
      const button = document.createElement('button');
      const src = art(id);
      button.innerHTML = `<img src="${src}" alt="" loading="lazy">
        <span>${name} <b>×${count}</b></span>${days <= 2 ? '<small>临期</small>' : ''}`;
      button.onclick = () => {
        dialog.querySelector('img').src = src;
        dialog.querySelector('h3').textContent = name;
        dialog.querySelector('p').textContent = `余量 ${count} 份 · 保质期 ${life} 天`;
        dialog.querySelector('strong').textContent = [
          '临期 · 今天到期', '临期 · 明天到期', '临期 · 还有 2 天到期'
        ][days] || `还有 ${days} 天到期`;
        eat.onclick = () => {
          if (!dialog.open) return;
          dialog.close();
          if (--stock[index][2] === 0) stock.splice(index, 1);
          render();
          (wall.children[index] || wall.lastElementChild || reset).focus();
        };
        dialog.showModal();
      };
      return button;
    }));
  }
  reset.click();
})();
