"""F18 分校区配送与通用食堂后端测试（Issue #621）。"""
import delivery_rules
import locations
from test_auth import ServiceFixture

TOWN = locations.REGION_GZ_UNIVERSITY_TOWN


def two_campus_merchant():
    return dict(
        name="阿婆轻食",
        supplyMode="CAMPUS_GROUP_MEAL",
        campusDeliveryRules=[
            dict(
                school="中山大学",
                campus="大学城校区",
                cutoffText="上午 10:30 截单",
                bookingWindowRules=[
                    dict(
                        id="r0",
                        slot="LUNCH",
                        repeat="WEEKLY",
                        weekDays=[1, 2, 3, 4, 5],
                        openMinuteOfDay=480,
                        cutoffMinuteOfDay=630,
                        pickupMinuteOfDay=720,
                    )
                ],
                pickupPoints=["明德园北门", "至善园一楼"],
                ruleNote="中大大学城工作日开团，按楼栋分袋",
            ),
            dict(
                school="华南理工大学",
                campus="大学城校区",
                cutoffText="上午 11:00 截单",
                bookingWindowRules=[
                    dict(
                        id="r0",
                        slot="LUNCH",
                        repeat="DAILY",
                        openMinuteOfDay=510,
                        cutoffMinuteOfDay=660,
                        pickupMinuteOfDay=735,
                    )
                ],
                pickupPoints=["C12 宿舍楼下", "二饭门口"],
                ruleNote="华工满十份发车",
            ),
        ],
    )


def park_canteen_and_stall_entries():
    return [
        dict(
            name="软件园二期员工食堂",
            supplyMode="PLACE",
            entryKind="PLACE",
            placeId="park-canteen-1",
            placeKind="CANTEEN",
            floor="1-3楼",
            location="B区东侧裙楼",
            ruleNote="园区工牌与移动支付均可",
            campusDeliveryRules=[
                dict(
                    school="",
                    campus="软件园二期",
                    cutoffText="11:30 现打现取",
                    pickupPoints=["二楼东侧取餐口", "一楼简餐窗口"],
                    ruleNote="非校园园区通用食堂，无需学校归属",
                )
            ],
        ),
        dict(
            name="潮汕牛肉粿条",
            supplyMode="PLACE",
            entryKind="PLACE",
            placeId="park-stall-1",
            placeKind="STALL",
            parentCanteenId="park-canteen-1",
            floor="二楼",
            location="扶梯上来左手边第二家",
            ruleNote="现烫鲜切，无档口编号也可定位",
        ),
    ]


class CampusDeliveryRulesTest(ServiceFixture):
    def setUp(self):
        super().setUp()
        self.server.admin_token = "admin"
        self.alice = self.login("alice@example.org")["token"]

    def make_content(self, merchants, **scope_fields):
        content = dict(
            name="分校区配送食单",
            author="小林",
            note="实测整理",
            senderAppVersion=dict(code=30, name="1.3"),
            schemaVersion=2,
            merchants=merchants,
        )
        content.update(scope_fields)
        return content

    def publish(self, content):
        submitted = self.post("works/submit", self.alice, content=content)
        self.assertEqual("pending", submitted["status"])
        return self.post(
            "admin/review",
            "admin",
            id=submitted["id"],
            entryIds=submitted["entryIds"],
            action="approve",
        )

    def test_region_scope_never_infers_delivery_campuses(self):
        # REGION 食单下未配置 campusDeliveryRules 的商家，配送校区列表必须为空，绝不从 10 校反推。
        plain_merchant = dict(name="区域探店团餐", supplyMode="CAMPUS_GROUP_MEAL")
        content = self.make_content([plain_merchant, two_campus_merchant()], scopeKind="REGION", region=TOWN)
        published = self.publish(content)

        listed = self.post("catalog", scopeVersion=2, region=TOWN)["works"]
        self.assertEqual(1, len(listed))
        work = listed[0]
        self.assertEqual(published["id"], work["id"])
        self.assertIs(False, work["crossCampusDelivery"])

        items_by_name = {item["name"]: item for item in work["items"]}
        self.assertEqual([], delivery_rules.explicit_delivery_campuses(items_by_name["区域探店团餐"]))
        self.assertIsNone(delivery_rules.rule_for_campus(items_by_name["区域探店团餐"], "中山大学", "大学城校区"))

        # 仅显式配置了 2 个校区的商家，只包含这 2 个校区，不推断广州大学城其余 8 校。
        explicit = delivery_rules.explicit_delivery_campuses(items_by_name["阿婆轻食"])
        self.assertEqual([("中山大学", "大学城校区"), ("华南理工大学", "大学城校区")], explicit)
        self.assertIsNone(delivery_rules.rule_for_campus(items_by_name["阿婆轻食"], "华南师范大学", "大学城校区"))

    def test_two_campus_merchant_round_trip_and_single_campus_partial_revision(self):
        # 1. Submission -> Moderation / Storage
        targets = [
            dict(school="中山大学", campus="大学城校区"),
            dict(school="华南理工大学", campus="大学城校区"),
        ]
        v1_content = self.make_content(
            [two_campus_merchant()],
            scopeKind="MULTI_CAMPUS",
            scopeTargets=targets,
        )
        v1 = self.publish(v1_content)
        self.assertEqual("published", v1["status"])
        self.assertEqual(1, v1["contentVersion"])

        # 2. Catalog read -> Preview (select) -> Import (deliver) -> Reopen (works/mine & version)
        listed = self.post("catalog", scopeVersion=2, school="中山大学", campus="大学城校区")["works"]
        self.assertEqual([v1["id"]], [w["id"] for w in listed])
        preview = self.post(
            "catalog/select",
            id=v1["id"],
            contentVersion=1,
            entryIds=v1["entryIds"],
        )
        delivered = self.post(
            "catalog/deliver",
            id=v1["id"],
            contentVersion=1,
            entryIds=v1["entryIds"],
            confirmToken=preview["confirmToken"],
        )
        reopened = self.post("works/mine", self.alice)["works"][0]

        for snapshot_merchant in (
            listed[0]["items"][0],
            preview["content"]["merchants"][0],
            delivered["content"]["merchants"][0],
            reopened["content"]["merchants"][0],
        ):
            sysu = delivery_rules.rule_for_campus(snapshot_merchant, "中山大学", "大学城校区")
            scut = delivery_rules.rule_for_campus(snapshot_merchant, "华南理工大学", "大学城校区")
            self.assertIsNotNone(sysu)
            self.assertIsNotNone(scut)
            self.assertEqual("上午 10:30 截单", sysu["cutoffText"])
            self.assertEqual(["明德园北门", "至善园一楼"], sysu["pickupPoints"])
            self.assertEqual("中大大学城工作日开团，按楼栋分袋", sysu["ruleNote"])
            self.assertEqual(630, sysu["bookingWindowRules"][0]["cutoffMinuteOfDay"])

            self.assertEqual("上午 11:00 截单", scut["cutoffText"])
            self.assertEqual(["C12 宿舍楼下", "二饭门口"], scut["pickupPoints"])
            self.assertEqual("华工满十份发车", scut["ruleNote"])
            self.assertEqual(660, scut["bookingWindowRules"][0]["cutoffMinuteOfDay"])

        # 3. Partial revision: ONLY revise 中山大学/大学城校区, preserving 华南理工大学 untouched
        updated_sysu_rule = dict(
            school="中山大学",
            campus="大学城校区",
            cutoffText="上午 10:15 截单",
            bookingWindowRules=[
                dict(
                    id="r0",
                    slot="LUNCH",
                    repeat="WEEKLY",
                    weekDays=[1, 2, 3, 4, 5],
                    openMinuteOfDay=480,
                    cutoffMinuteOfDay=615,
                    pickupMinuteOfDay=710,
                )
            ],
            pickupPoints=["明德园北门", "至善园一楼", "格致园西门"],
            ruleNote="中大大学城提前 15 分钟截单",
        )
        revised_merchant = delivery_rules.revise_campus_rule(
            reopened["content"]["merchants"][0],
            updated_sysu_rule,
        )
        v2_content = dict(reopened["content"], merchants=[revised_merchant])
        v2 = self.post(
            "works/submit",
            self.alice,
            id=v1["id"],
            baseVersion=1,
            entryIds=v1["entryIds"],
            content=v2_content,
        )
        self.assertEqual("published", v2["status"])
        self.assertEqual(2, v2["contentVersion"])

        # 4. Re-import v2 and verify untouched campus + updated campus
        preview_v2 = self.post(
            "catalog/select",
            id=v1["id"],
            contentVersion=2,
            entryIds=v2["entryIds"],
        )
        delivered_v2 = self.post(
            "catalog/deliver",
            id=v1["id"],
            contentVersion=2,
            entryIds=v2["entryIds"],
            confirmToken=preview_v2["confirmToken"],
        )
        m_v2 = delivered_v2["content"]["merchants"][0]
        sysu_v2 = delivery_rules.rule_for_campus(m_v2, "中山大学", "大学城校区")
        scut_v2 = delivery_rules.rule_for_campus(m_v2, "华南理工大学", "大学城校区")

        self.assertEqual("上午 10:15 截单", sysu_v2["cutoffText"])
        self.assertEqual(615, sysu_v2["bookingWindowRules"][0]["cutoffMinuteOfDay"])
        self.assertEqual(["明德园北门", "至善园一楼", "格致园西门"], sysu_v2["pickupPoints"])
        self.assertEqual("中大大学城提前 15 分钟截单", sysu_v2["ruleNote"])

        # 华工校区规则一字未改
        self.assertEqual("上午 11:00 截单", scut_v2["cutoffText"])
        self.assertEqual(660, scut_v2["bookingWindowRules"][0]["cutoffMinuteOfDay"])
        self.assertEqual(["C12 宿舍楼下", "二饭门口"], scut_v2["pickupPoints"])
        self.assertEqual("华工满十份发车", scut_v2["ruleNote"])

        # 历史版本 v1 仍可回溯
        hist_v1 = self.post("works/version", self.alice, id=v1["id"], version=1)
        self.assertEqual(
            "上午 10:30 截单",
            delivery_rules.rule_for_campus(hist_v1["content"]["merchants"][0], "中山大学", "大学城校区")["cutoffText"],
        )

    def test_non_campus_park_canteen_and_named_stall_round_trip(self):
        # 1. Submission -> Moderation / Storage (ANYWHERE, no school required)
        v1_content = self.make_content(
            park_canteen_and_stall_entries(),
            name="软件园二期午餐地图",
            scopeKind="ANYWHERE",
        )
        v1 = self.publish(v1_content)
        self.assertEqual("published", v1["status"])
        self.assertEqual("", v1["content"]["school"])
        self.assertEqual("", v1["content"]["campus"])

        # 2. Catalog read -> Preview -> Import
        listed = self.post("catalog", scopeVersion=2)["works"]
        self.assertEqual(1, len(listed))
        preview = self.post(
            "catalog/select",
            id=v1["id"],
            contentVersion=1,
            entryIds=v1["entryIds"],
        )
        delivered = self.post(
            "catalog/deliver",
            id=v1["id"],
            contentVersion=1,
            entryIds=v1["entryIds"],
            confirmToken=preview["confirmToken"],
        )
        canteen, stall = delivered["content"]["merchants"]
        self.assertTrue(delivery_rules.is_non_campus_canteen(canteen))
        self.assertTrue(delivery_rules.is_named_stall(stall))
        self.assertEqual("CANTEEN", canteen["placeKind"])
        self.assertEqual("1-3楼", canteen["floor"])
        self.assertEqual("B区东侧裙楼", canteen["location"])
        park_rule = delivery_rules.rule_for_campus(canteen, "", "软件园二期")
        self.assertIsNotNone(park_rule)
        self.assertEqual("", park_rule["school"])
        self.assertEqual("11:30 现打现取", park_rule["cutoffText"])

        # Named stall: no numbering, no placeholder merchant, preserves floor / location / parentCanteenId
        self.assertEqual("STALL", stall["placeKind"])
        self.assertEqual("PLACE", stall["entryKind"])
        self.assertEqual("二楼", stall["floor"])
        self.assertEqual("扶梯上来左手边第二家", stall["location"])
        self.assertNotIn("stall", stall)
        self.assertEqual(canteen["placeId"], stall["parentCanteenId"])
        self.assertTrue(canteen["placeId"].startswith("jp1_"))

        # 3. Partial revision on stall location only -> v2 -> re-import
        reopened = self.post("works/mine", self.alice)["works"][0]
        revised_merchants = list(reopened["content"]["merchants"])
        revised_merchants[1] = dict(revised_merchants[1], location="扶梯上来左手边第二家（靠窗）")
        v2 = self.post(
            "works/submit",
            self.alice,
            id=v1["id"],
            baseVersion=1,
            entryIds=v1["entryIds"],
            content=dict(reopened["content"], merchants=revised_merchants),
        )
        self.assertEqual("published", v2["status"])
        self.assertEqual(2, v2["contentVersion"])

        preview_v2 = self.post(
            "catalog/select",
            id=v1["id"],
            contentVersion=2,
            entryIds=v2["entryIds"],
        )
        delivered_v2 = self.post(
            "catalog/deliver",
            id=v1["id"],
            contentVersion=2,
            entryIds=v2["entryIds"],
            confirmToken=preview_v2["confirmToken"],
        )
        canteen_v2, stall_v2 = delivered_v2["content"]["merchants"]
        self.assertEqual(canteen["placeId"], canteen_v2["placeId"])
        self.assertEqual(canteen_v2["placeId"], stall_v2["parentCanteenId"])
        self.assertEqual("二楼", stall_v2["floor"])
        self.assertEqual("扶梯上来左手边第二家（靠窗）", stall_v2["location"])
        self.assertEqual(park_rule, delivery_rules.rule_for_campus(canteen_v2, "", "软件园二期"))

    def test_validation_rejects_duplicate_campus_blank_campus_and_forbidden_contacts(self):
        # Blank campus rejected
        bad_blank = dict(
            name="轻食",
            supplyMode="CAMPUS_GROUP_MEAL",
            campusDeliveryRules=[dict(school="中山大学", campus="  ", cutoffText="10:30")],
        )
        self.post(
            "works/submit",
            self.alice,
            status=400,
            content=self.make_content([bad_blank], scopeKind="ANYWHERE"),
        )

        # Duplicate (school, campus) on same merchant rejected
        bad_dup = dict(
            name="轻食",
            supplyMode="CAMPUS_GROUP_MEAL",
            campusDeliveryRules=[
                dict(school="中山大学", campus="大学城校区", cutoffText="10:30"),
                dict(school="中山大学", campus="大学城校区", cutoffText="11:00"),
            ],
        )
        resp = self.post(
            "works/submit",
            self.alice,
            status=400,
            content=self.make_content([bad_dup], scopeKind="ANYWHERE"),
        )
        self.assertEqual("duplicate_campus_rule", resp["detail"])

        # Contact leak inside cutoffText / pickupPoints / location rejected
        for field_patch in (
            dict(campusDeliveryRules=[dict(school="中大", campus="南校", cutoffText="加微 wx123456")]),
            dict(campusDeliveryRules=[dict(school="中大", campus="南校", pickupPoints=["电话 13800001111"])]),
            dict(location="加群联系 https://example.com"),
        ):
            bad_contact = dict(name="轻食", supplyMode="CAMPUS_GROUP_MEAL", **field_patch)
            resp = self.post(
                "works/submit",
                self.alice,
                status=400,
                content=self.make_content([bad_contact], scopeKind="ANYWHERE"),
            )
            self.assertEqual("contact_or_link", resp["detail"])
