"""
Platform actions for the in-product assistant: the assistant does a job in the admin portal the way
the admin would, through the same APIs the admin's screens call, with the admin's own login.

Flow for every action (tools.py):
  1. understand  — search_capabilities (the capability map) and the action catalogue
  2. check       — platform_action(dry_run=true): resolves names, reads the institute's settings and
                   records, validates, and returns what is missing so the model can ask
  3. preview     — platform_action(dry_run=false): a confirmation card; nothing runs before Confirm
  4. do          — the card's Confirm runs the action with the admin's JWT; long ones run as a
                   background job that reports progress on the card (jobs.py)
  5. show        — open_page moves the admin portal to the page the action works on

Nothing here writes to the database except the assistant's own records (attachments, cards).
Every change to institute data goes through a platform API under the admin's own permissions.
"""
