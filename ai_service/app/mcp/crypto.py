"""
Token hashing + at-rest encryption for the MCP OAuth store.

Two different primitives, for two different jobs:

* MCP access/refresh tokens we ISSUE are stored as SHA-256 hashes. We only ever
  need to look one up by its value, never to read it back, so a stolen DB dump
  yields nothing usable.
* The caller's PLATFORM tokens (the Vacademy JWT + refresh token) must be
  replayed to admin-core on every tool call, so they have to be recoverable.
  Those are Fernet-encrypted with ``MCP_TOKEN_ENCRYPTION_KEY``.

If no encryption key is configured the service refuses to start the MCP server
(see app_factory) rather than silently persisting platform credentials in clear.
"""
from __future__ import annotations

import base64
import hashlib
import hmac
import logging
import re
import secrets
from typing import Any, Optional, Sequence

from cryptography.fernet import Fernet, InvalidToken

logger = logging.getLogger(__name__)

#: Prefixes make a leaked string identifiable at a glance (and greppable in logs
#: if one ever escapes, which it must not).
ACCESS_TOKEN_PREFIX = "vcm_at_"
REFRESH_TOKEN_PREFIX = "vcm_rt_"
AUTH_CODE_PREFIX = "vcm_ac_"

#: What ``new_token`` makes for an access token: the prefix and 32 bytes in unpadded url-safe base64.
_ACCESS_TOKEN_RE = re.compile(rf"{ACCESS_TOKEN_PREFIX}[A-Za-z0-9_-]{{43}}")


def new_token(prefix: str) -> str:
    """A 256-bit URL-safe secret. Well past the 128-bit floor RFC 6749 sets."""
    return f"{prefix}{secrets.token_urlsafe(32)}"


def has_access_token_shape(token: str) -> bool:
    """False for a value this server cannot have issued as an access token."""
    return _ACCESS_TOKEN_RE.fullmatch(token) is not None


def hash_token(token: str) -> str:
    """Stable lookup key for an issued token. Not reversible."""
    return hashlib.sha256(token.encode("utf-8")).hexdigest()


def tokens_equal(a: str, b: str) -> bool:
    """Constant-time comparison for secrets compared outside the DB."""
    return hmac.compare_digest(a or "", b or "")


class TokenCipher:
    """Fernet wrapper that fails loudly on a bad key and quietly on bad data."""

    def __init__(self, key: Optional[str], previous: Sequence[str] = ()):
        if not key:
            raise ValueError(
                "MCP_TOKEN_ENCRYPTION_KEY is not set — refusing to store platform "
                "credentials unencrypted."
            )
        self._fernet = Fernet(self._coerce_key(key))
        # Read-only: rows written before the key changed. New rows always use ``key``.
        self._previous = [Fernet(self._coerce_key(k)) for k in previous if k]

    @staticmethod
    def _coerce_key(key: str) -> bytes:
        """
        Accept either a real Fernet key (32 url-safe base64 bytes) or an
        arbitrary passphrase, which we stretch to a valid key. The passphrase
        path keeps ops simple; a generated Fernet key remains the better choice.
        """
        raw = key.strip().encode("utf-8")
        try:
            Fernet(raw)
            return raw
        except (ValueError, TypeError):
            digest = hashlib.sha256(raw).digest()
            return base64.urlsafe_b64encode(digest)

    def encrypt(self, plaintext: Optional[str]) -> Optional[str]:
        if not plaintext:
            return None
        return self._fernet.encrypt(plaintext.encode("utf-8")).decode("ascii")

    def decrypt(self, ciphertext: Optional[str]) -> Optional[str]:
        if not ciphertext:
            return None
        for index, fernet in enumerate((self._fernet, *self._previous)):
            try:
                plain = fernet.decrypt(ciphertext.encode("ascii")).decode("utf-8")
            except (InvalidToken, ValueError, TypeError):
                continue
            if index > 0:
                logger.warning("MCP_TOKEN_PREVIOUS_KEY_USED index=%s", index)
            return plain
        # Key rotated, or a corrupt row. Treat as "no credential" — the
        # caller then fails the request and the client re-authorizes.
        logger.warning("MCP token decryption failed (key rotated or corrupt row).")
        return None


def platform_cipher(settings: Any) -> TokenCipher:
    """The cipher for stored platform tokens: writes with the current key, reads older ones too."""
    previous = getattr(settings, "previous_mcp_encryption_keys", None)
    return TokenCipher(settings.resolve_mcp_encryption_key(), previous() if callable(previous) else ())


__all__ = [
    "ACCESS_TOKEN_PREFIX",
    "REFRESH_TOKEN_PREFIX",
    "AUTH_CODE_PREFIX",
    "new_token",
    "has_access_token_shape",
    "hash_token",
    "tokens_equal",
    "TokenCipher",
    "platform_cipher",
]
