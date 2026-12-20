(() => {
  const base = document.currentScript.src;
  const root = document.querySelector("#trial");
  const find = selector => root.querySelector(selector);
  const choices = [...root.querySelectorAll(".choices button")];
  const face = find(".face");
  const back = find(".back");

  const rice = [
    ["r02_egg_fried_rice", "黄金蛋炒饭", 12, "米粒裹满蛋香，简单又管饱。"],
    ["r03_thai_basil_rice", "泰式打抛饭", 18, "罗勒配辣椒，正好给午饭提提神。"],
    ["r04_curry_rice", "浓香咖喱饭", 16, "浓稠的咖喱汁，最适合拌着米饭吃。"],
    ["braised_pork_rice", "慢炖卤肉饭", 15, "想吃软糯的，试试炖到酥软的卤肉。"],
    ["tomato_egg_rice", "番茄鸡蛋饭", 11, "酸甜的番茄汁，拌饭特别开胃。"],
  ];
  const bread = [
    ["b03_blueberry", "蓝莓贝果", 9, "果香里带点酸，越嚼越有味。"],
    ["b06_raisin", "葡萄干吐司", 8, "松软里藏着果干，配杯牛奶刚好。"],
    ["b07_pretzel_bun", "碱水面包", 7, "喜欢有嚼劲的？试试这层薄韧的皮。"],
    ["b09_salt_roll", "海盐卷", 6, "盐粒衬出黄油香，趁热撕着吃。"],
    ["b12_baguette", "原味法棍", 10, "咔嚓一口脆皮，蘸汤吃也香。"],
  ];
  const sweet = [
    ["d05_cake", "奶油蛋糕", 16, "想认真犒劳一下自己，就来一块。"],
    ["d06_tart", "酥皮蛋挞", 5, "只想甜一小口？酥皮裹着嫩蛋心。"],
    ["d07_pudding", "焦糖布丁", 8, "焦糖微苦，刚好平衡奶香。"],
    ["d08_icecream", "冰淇淋", 9, "吃完辣的，来一口冰凉的甜。"],
    ["d01_boba", "珍珠奶茶", 12, "想边走边喝，还有珍珠可以嚼。"],
    ["d04_yogurt", "酸奶杯", 10, "酸酸甜甜，适合饭后来几勺。"],
  ];
  const pools = [rice, bread, sweet];
  const mixedPool = pools.flat();
  let deck = [];
  let index;
  let preference;

  function shuffled(items) {
    const result = items.slice();
    for (let i = result.length - 1; i > 0; i--) {
      const j = Math.floor(Math.random() * (i + 1));
      [result[i], result[j]] = [result[j], result[i]];
    }
    return result;
  }

  function deal(choice) {
    preference = choice;
    choices.forEach((button, i) => button.setAttribute("aria-pressed", i === choice));
    let next;
    if (choice) {
      next = shuffled(pools[choice - 1]).slice(0, 5);
    } else {
      const categoryPicks = pools.map(pool => shuffled(pool)[0]);
      const remaining = shuffled(mixedPool.filter(card => !categoryPicks.includes(card)));
      next = shuffled([...categoryPicks, ...remaining.slice(0, 2)]);
    }
    if (next[0] === deck[0]) next.push(next.shift());
    deck = next;
    back.hidden = false;
    face.hidden = find(".actions").hidden = find(".foot").hidden = true;
  }

  const saved = new Set();
  const shops = ["稻香小馆", "麦穗面包房", "半糖小铺"];
  function merchant(card) {
    const category = pools.findIndex(group => group.includes(card));
    const favorite = pools[category].indexOf(card) % 2 === 0;
    return favorite ? "★ 已收藏 · " + shops[category] : ["一碗饭", "晨光烘焙", "小满甜品"][category];
  }

  function updateSaved() {
    const list = find("ul");
    find(".comparison").hidden = !saved.size;
    find(".save").textContent = saved.has(deck[index]) ? "取消备选" : "留备选";
    list.replaceChildren();
    for (const card of saved) {
      const [, name, price] = card;
      const row = document.createElement("li");
      row.innerHTML = `<span>${name}<small>${merchant(card)}</small></span>
        <b>¥${price}</b><button aria-label="移除${name}">×</button>`;
      row.querySelector("button").onclick = () => {
        saved.delete(card);
        updateSaved();
        (find("li button") || (back.hidden ? find(".save") : back)).focus();
      };
      list.append(row);
    }
  }

  find(".save").onclick = () => {
    const card = deck[index];
    if (saved.has(card)) saved.delete(card);
    else saved.add(card);
    updateSaved();
  };

  function reveal(position) {
    index = position;
    const [image, name, price, reason] = deck[index];
    updateSaved();
    find(".shop").textContent = merchant(deck[index]);
    back.hidden = true;
    face.hidden = find(".actions").hidden = find(".foot").hidden = false;
    find(".count").textContent = (index + 1) + " / 5";
    find(".face img").src = new URL("assets/food_" + image + ".webp", base);
    find(".face img").alt = name;
    find("h3").textContent = name;
    find("strong").textContent = "示例价 ¥" + price;
    find(".face p").textContent = reason;
    find(".previous").disabled = index === 0;
    find(".next").disabled = index === 4;
    find("[role=status]").textContent = index === 4 ? "五张翻完，胃投票了吗？" : "";
  }

  choices.forEach((button, i) => button.onclick = () => deal(i));
  back.onclick = () => {
    reveal(0);
    find(".save").focus({preventScroll: true});
  };
  function move(step) {
    reveal(index + step);
    // Keep keyboard navigation in the deck when the active button becomes disabled.
    if (index === 0) find(".next").focus({preventScroll: true});
    if (index === 4) find(".previous").focus({preventScroll: true});
  }
  find(".previous").onclick = () => move(-1);
  find(".next").onclick = () => move(1);
  find(".shuffle").onclick = () => {
    deal(preference);
    back.focus({preventScroll: true});
  };
  deal(0);
})();
