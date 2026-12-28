"""A SUPPORT contact reaches the admin's support list (siteAssistant.leads.supportCampaignId)
when one is set; without it, it still goes to the default website-leads list (campaign_id None)."""
from site_assistant_fakes import INST, TAG  # noqa: E402
from test_site_assistant_api import BASE, api, open_hosted  # noqa: E402,F401  (api is a fixture)


def _support_contact(api):
    s = open_hosted(api).json()
    r = api.client.post(f"{BASE}/sessions/{s['session_id']}/contact",
                        json={"kind": "SUPPORT", "full_name": "A", "email": "a@b.co", "consent": True},
                        headers={"Authorization": f"Bearer {s['token']}"})
    assert r.status_code == 200
    return api.admin_core.leads[-1]


def test_support_contact_lands_in_the_support_list_when_set(api):
    sa = api.admin_core.catalogues[(INST, TAG)]["globalSettings"]["siteAssistant"]
    sa["leads"]["supportCampaignId"] = "camp-help"
    lead = _support_contact(api)
    assert lead["kind"] == "SUPPORT" and lead["campaign_id"] == "camp-help"


def test_support_contact_keeps_the_default_list_when_not_set(api):
    lead = _support_contact(api)
    assert lead["kind"] == "SUPPORT" and lead["campaign_id"] is None
