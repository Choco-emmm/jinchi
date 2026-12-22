# A05 翻牌卡与餐次选择

对应 [#482](https://github.com/Choco-emmm/jinchi/issues/482) 和 [#475](https://github.com/Choco-emmm/jinchi/issues/475) 画面 01、04。沿用真实候选池、本餐条件、推荐理由、精选分组、备选与选定后的业务入口，不引入模拟数据，也不把翻牌接到下单或记餐。

| 原入口 | 现入口与条件 | 应用宿主或页面用例 |
| --- | --- | --- |
| 点牌揭晓封面 | 候选池有牌时自动露出首张。筛选、调整条件、换组、重新洗牌或再翻一组后同样自动露出，不额外计入翻牌动作。 | EatDecisionSectionUiTest.homeImmediatelyShowsTheTopCardAndShowsRoundLimitedProgressAndEvidence、conditionsPanelExplainsMeaningAndOnlyRedealsWhenChanged |
| 旧底部文字「留备选」和右滑保留 | 卡片右上角爱心，48dp 点击区。未保存为空心并描述「留备选」，已保存为实心并描述「已留备选」。再次点击移除备选，右滑保留继续可用。 | EatDecisionSectionUiTest.cardActionsKeepOrderedHeartTogglesAndAiDoesNotFlipOrChoose |
| 卡底「换一家 / 就吃它」 | 三个等宽按钮从左到右为浅底描边「换一个」、叶绿「AI 帮我选」、橘红「就吃这个」。窄于 280dp 或字号大于 1.25 倍时纵向排列。 | EatDecisionSectionUiTest.cardActionsKeepOrderedHeartTogglesAndAiDoesNotFlipOrChoose、DeckVisualProofTest.flipCard_narrowLargeTextVisualProof |
| 独立的 AI 推荐区 | 卡底「AI 帮我选」滚动定位到既有 AI 推荐区，只唤起位置，不翻牌、不选定商家，也不自行发起模型请求。 | DailyRecommendationHostIntegrationTest.offlineDeckUsesOnlyCurrentSessionOnReturnAndComparison、EatDecisionSectionUiTest.cardActionsKeepOrderedHeartTogglesAndAiDoesNotFlipOrChoose |
| 底部备选入口与独立目标餐次条 | 顶部一行左侧是目标餐次按钮，右侧是「本餐备选 N ›」。备选为零时仍可打开共享比较面板。 | EatDecisionSectionUiTest.mealTargetSelectorAndAlternativeEntryShareTheTopRow |
| 原分散的团餐餐次选择 | 目标餐次与校园团餐筛选共用底部面板。横向 7 天日期栏只浏览日期，点餐段才提交。只显示可用餐段并保留夜宵，团餐筛选额外显示「全部可订」。 | MealTargetSelectorUiTest.pickerBrowsesSevenDaysInOneSlotRowAndOnlyCommitsWhenSlotTapped、pickerOnlyShowsAllOptionForBookableFilter、HomeBookableMealsUiTest.selectingCampusMealChangesDeckButDeckAndAllHaveIndependentScopes |

## 视觉与业务边界

DeckVisualProofTest 使用 Robolectric API 35 原生绘制，在 `app/build/reports/deck` 输出 `light-first.png`、`light-second.png`、`dark-second.png`、`dark-third.png`、`light-empty.png`、`narrow-large-light.png`、`narrow-large-dark.png`、`picker-light.png`、`picker-dark.png`。常规字号检查浅色和深色翻牌单卡、序号、爱心、暖色点纹、深色描边、短硬阴影及三色按钮。320dp 宽加 1.6 倍字号检查「换一个 / AI 帮我选 / 就吃这个」纵向堆叠。餐次面板检查浅深色下四个餐段完整可见，夜宵不被裁切。

翻牌仍是本地操作，换牌和筛选不调用模型。选定走原有渠道或团餐入口，囤货走原有确认，不会因翻牌自动下单或记餐。候选失效时继续显示「已失效，仅供回看」。备选按日期和餐段隔离，跨日切换不会复用旧日期的备选。原「点牌揭晓」封面和底部重复的「重新洗牌」入口已移除，重新洗牌只在头部保留唯一入口，调整条件的换组入口仍在「本餐条件」。

AI 按钮按要求先接现有入口，因此本地翻牌不会直接弹出新 AI 输入框。未配置 AI 或离线时仍可继续本地翻牌和查看既有失败提示，既有主动授权的定时任务不受影响。