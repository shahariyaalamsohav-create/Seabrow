import unittest

from sra_core import (
    ProxyProfile,
    default_clicker_profiles,
    export_profiles_json,
    export_profiles_uri_lines,
    extract_c_users,
    extract_otp_code,
    generate_passwords,
    match_clicker_profile,
    merge_proxy_profiles,
    parse_profile_node_signal,
    parse_proxy_import,
    parse_proxy_signal_value,
    parse_uid_inputs,
)


class TestSraCore(unittest.TestCase):
    def test_proxy_transfer_json_and_uri_roundtrip(self) -> None:
        original = [
            ProxyProfile(id="p1", name="US Main", type="SOCKS5", host="198.51.100.1", port=1080, username="u", password="p:1"),
            ProxyProfile(id="p2", name="DE HTTP", type="HTTP", host="proxy.example.org", port=8080),
        ]
        exported = export_profiles_json(original)
        imported = parse_proxy_import(exported)
        self.assertEqual(len(imported), 2)
        self.assertEqual(imported[0].name, "US Main")
        self.assertEqual(imported[0].password, "p:1")
        self.assertEqual(imported[1].type, "HTTP")

        uri_text = export_profiles_uri_lines(original)
        self.assertIn("socks5://", uri_text)
        mixed = parse_proxy_import(f"{uri_text}\n192.0.2.5:1080:bob:sec:ret\ncarol:pw@192.0.2.6:3128")
        self.assertEqual(len(mixed), 4)

        merged, added, skipped = merge_proxy_profiles(original, mixed)
        self.assertEqual(added, 2)
        self.assertEqual(skipped, 2)
        self.assertEqual(len(merged), 4)

    def test_auto_clicker_profiles_and_firebase_parser(self) -> None:
        profiles = default_clicker_profiles()
        self.assertEqual([p.firebase_node_name for p in profiles], [
            "auto_clicker_p1",
            "auto_clicker_p2",
            "auto_clicker_p3",
        ])
        self.assertEqual(match_clicker_profile(profiles, "auto_clicker_p3").id, "profile3")
        self.assertEqual(match_clicker_profile(profiles, "P2").id, "profile2")

        self.assertEqual(
            parse_profile_node_signal("profile3", {"action": "start_click", "delay": 250}),
            ("start", "profile3", 250),
        )
        self.assertEqual(parse_profile_node_signal("profile1", False), ("stop", "profile1", None))
        self.assertEqual(parse_proxy_signal_value({"action": "connect"}), "connect")
        self.assertEqual(parse_proxy_signal_value("disconnect"), "disconnect")

    def test_arabic_and_mime_otp_extraction(self) -> None:
        arabic_html = "<div>رمز التأكيد الخاص بك هو <b>٤٨٢٩١٣</b></div><p>94025 Menlo Park</p>"
        self.assertEqual(extract_otp_code(arabic_html), "482913")

        raw_mime = (
            "Content-Type: text/plain; charset=utf-8\r\n"
            "Content-Transfer-Encoding: quoted-printable\r\n\r\n"
            "FB-73921 is your confirmation code.\r\n"
        )
        self.assertEqual(extract_otp_code(raw_mime), "73921")

    def test_mtool_helpers(self) -> None:
        cookies = "sb=abc; c_user=100012345678901; xs=xyz\ninvalid line"
        self.assertEqual(extract_c_users(cookies), ["100012345678901"])
        self.assertEqual(parse_uid_inputs(cookies)[0][0], "100012345678901")

        pws = generate_passwords(length=16, quantity=5)
        self.assertEqual(len(pws), 5)
        self.assertTrue(all(len(pw) == 16 for pw in pws))


if __name__ == "__main__":
    unittest.main()
