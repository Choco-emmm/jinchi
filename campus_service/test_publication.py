import test_auth


def sample():
    return dict(school="示例大学", campus="北区", name="午餐", author="小林", note="周一",
                senderAppVersion=dict(code=20, name="1.2"), schemaVersion=2,
                merchants=[dict(name="饭团", supplyMode="CAMPUS_GROUP_MEAL", pickupPoints=["北门"])])


class PublicationTest(test_auth.ServiceFixture):
    def test_private_submission_restores_on_other_device(self):
        alice = self.login("alice@example.org")["token"]
        bob = self.login("bob@example.org")["token"]
        self.post("works/submit", status=401, content=sample())
        first = self.post("works/submit", alice, content=sample())
        self.assertEqual("pending", first["status"])
        self.assertEqual(sample(), first["content"])
        self.assertEqual([], self.post("works/mine", bob)["works"])
        self.now += 61
        second = self.login("alice@example.org")["token"]
        self.assertEqual([first], self.post("works/mine", second)["works"])

