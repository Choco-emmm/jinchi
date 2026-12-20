(() => {
  const group = document.getElementById("group");
  const next = group.querySelector(".gr-next");
  const status = group.querySelector(".gr-status");
  const hint = group.querySelector(".gr-hint");
  const pickup = group.querySelector(".gr-pickup");
  const pickupCopy = group.querySelector(".gr-pickup-copy");
  const pickupStatus = group.querySelector(".gr-status");
  const pickupPoints = ["南门", "三饭东门"];
  let pickupIndex = 0;
  pickup.addEventListener("click", () => {
    pickupIndex = (pickupIndex + 1) % pickupPoints.length;
    pickup.textContent = pickupPoints[pickupIndex];
    pickupCopy.textContent = `标记后，首页「待取餐」会列出取餐时间和地点。到${pickupPoints[pickupIndex]}拿上饭，吃完还能顺手记一餐。`;
    pickupStatus.textContent = `今吃 · 开团活动 · ${pickupPoints[pickupIndex]}取餐`;
  });
  const steps = [
    [status.textContent, hint.textContent, next.textContent],
    ["商家渠道 · 模拟下单完成", "回到今吃，手动标记这份晚餐。标记只用来提醒自己取餐。", "标记已跟团"],
    ["首页 · 待取餐", `已跟团，17:30 到${pickupPoints[pickupIndex]}取餐。出发前记得看看商家有没有新通知。`, "已取餐"],
    ["今晚 · 已取餐", "趁热吃吧！吃完可以把这份晚饭记进用餐记录。", "记一餐"],
    ["用餐记录 · 晚餐", "已记下今晚的泰式打抛饭。本次演示不会保存到你的手机。", "再试一次"],
  ];
  let step = 0;
  next.addEventListener("click", () => {
    step = (step + 1) % steps.length;
    [status.textContent, hint.textContent, next.textContent] = steps[step];
  });
})();
