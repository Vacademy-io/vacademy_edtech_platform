import hashlib
import logging
import os
import secrets
from datetime import datetime
from functools import lru_cache
from typing import Optional

from pydantic import Field, field_validator
from pydantic_settings import BaseSettings, SettingsConfigDict
from dotenv import load_dotenv

from .constants.model_defaults import NON_GLM_FALLBACK


def _load_env_file() -> None:
    """
    Load environment variables from a .env file based on APP_ENV.
    Default APP_ENV is 'stage'. Supports:
      - .env
      - .env.<APP_ENV> (e.g., .env.stage)
    Files later in the list override earlier ones.
    """
    app_env = os.getenv("APP_ENV", "stage")

    # Load base .env first, then env-specific to allow overrides
    base_env = os.path.join(os.getcwd(), ".env")
    load_dotenv(dotenv_path=base_env, override=False)

    env_specific = os.path.join(os.getcwd(), f".env.{app_env}")
    if os.path.exists(env_specific):
        load_dotenv(dotenv_path=env_specific, override=True)


_load_env_file()

# SHA-256 (hex) of the platform JWT signing key used before the rotation. The key
# itself is not in the code: only this digest, so a configured key can be
# recognised as the old one (see is_legacy_jwt_key).
LEGACY_JWT_KEY_SHA256 = "f427300fbad3130cc5b6fcd1325b3da830b543bc7b2a43a731fd4b8b7e6887e8"

# Used only when JWT_SECRET_KEY is unset: a random key for this process, never a
# built-in value. create_app() refuses to start that way unless
# SECURITY_JWT_ALLOW_EPHEMERAL_KEY is true (local development).
_EPHEMERAL_JWT_SECRET = secrets.token_hex(32)


def is_legacy_jwt_key(key: Optional[str]) -> bool:
    """True when key is the old public signing key (compared by digest, never logged)."""
    if not key:
        return False
    return hashlib.sha256(key.strip().encode("utf-8")).hexdigest() == LEGACY_JWT_KEY_SHA256


def legacy_key_mode(settings) -> str:
    """accept | log | refuse for tokens that verify only with the old public key."""
    mode = (getattr(settings, "jwt_legacy_key_mode", "") or "").strip().lower()
    if mode == "enforce":
        mode = "refuse"
    if mode in ("accept", "log", "refuse"):
        return mode
    return "log" if bool(getattr(settings, "jwt_accept_legacy_key", True)) else "refuse"


def _log_or_enforce(value) -> str:
    """The value of a staged switch: `enforce` when it is that word (any letter case), `log` for anything else."""
    return "enforce" if isinstance(value, str) and value.strip().lower() == "enforce" else "log"


def token_text_mode(settings) -> str:
    """log | enforce for a token that verifies but is not written as it was issued. Only "enforce" enforces."""
    return _log_or_enforce(getattr(settings, "ai_token_text_mode", ""))


def token_kind_mode(settings) -> str:
    """log | enforce for a token that verifies but is not an access token (security.is_access_token)."""
    return _log_or_enforce(getattr(settings, "ai_token_kind_mode", ""))


def ended_login_check_mode(settings) -> str:
    """log | enforce for a login that was ended, where a token is read without asking auth-service who it is."""
    return _log_or_enforce(getattr(settings, "ai_ended_login_check_mode", ""))


def institute_pin_mode(settings) -> str:
    """log | enforce for the institute a route acts on and the roles held there (core/institute_pin.py)."""
    return _log_or_enforce(getattr(settings, "ai_institute_pin_mode", ""))


def chat_record_mode(settings) -> str:
    """enforce | log for the learner's own record in a chat without a confirmed sign-in
    (core/chat_auth.learner_record_open). Only "log" logs."""
    value = getattr(settings, "ai_chat_record_mode", "")
    return "log" if isinstance(value, str) and value.strip().lower() == "log" else "enforce"


def _env_flag(name: str, default: bool) -> bool:
    raw = (os.getenv(name) or "").strip().lower()
    if not raw:
        return default
    return raw in ("1", "true", "yes", "on")


#: Worker threads on the MCP control, verify and OAuth lanes (app/mcp/lanes.py).
MCP_CONTROL_WORKERS = 2
MCP_VERIFY_WORKERS = 2
MCP_OAUTH_WORKERS = 2


class Settings(BaseSettings):
    """
    Application settings loaded from environment variables.
    """
    
    model_config = SettingsConfigDict(
        env_file=".env",
        env_file_encoding="utf-8",
        case_sensitive=False,
        extra="ignore"
    )

    # App
    app_name: str = "AI Service"
    app_env: str = "stage"
    api_base_path: str = "/ai-service"
    host: str = "0.0.0.0"
    port: int = 8077

    # CORS
    cors_allow_origins: str = "*"  # comma-separated list
    cors_allow_credentials: bool = True
    cors_allow_methods: str = "*"
    cors_allow_headers: str = "*"

    # Database (connect to admin-core-service DB)
    # Preferred: provide a SQLAlchemy/Psycopg URL via DATABASE_URL
    database_url: Optional[str] = None
    # Fallbacks to build URL:
    db_username: Optional[str] = os.getenv("DB_USERNAME")
    db_password: Optional[str] = os.getenv("DB_PASSWORD")
    db_host: Optional[str] = os.getenv("DB_HOST")
    db_port: Optional[int] = int(os.getenv("DB_PORT", "5432"))
    db_name: Optional[str] = os.getenv("DB_NAME")
    db_schema: Optional[str] = os.getenv("DB_SCHEMA")  # optional; defaults to DB default search_path
    # If only JDBC URL is available from admin core envs, we can parse it
    admin_core_jdbc_url: Optional[str] = os.getenv("ADMIN_CORE_SERVICE_DB_URL")

    # HOTFIX (ppt-anim backfill): the media-service Postgres is a SEPARATE DB, so
    # reading its file_metadata needs its own DSN, e.g.
    # postgresql://user:pass@host:5432/media_service
    media_service_db_url: Optional[str] = os.getenv("MEDIA_SERVICE_DB_URL")

    # SQLAlchemy pool tuning
    db_pool_size: int = 10
    db_max_overflow: int = 20
    db_pool_timeout_seconds: int = 30
    db_pool_recycle_seconds: int = 1800  # 30 minutes
    # Trigger git status

    # LLM Configuration - Using OpenRouter (your working API key)
    llm_base_url: str = "https://openrouter.ai/api/v1/chat/completions"
    openrouter_api_key: Optional[str] = None  # Will be populated from OPENROUTER_API_KEY env var
    # Isoquant (OpenAI-compatible gateway). Only models listed in the route map
    # (services/llm_router.py) go there; unset = everything stays on OpenRouter.
    isoquant_api_key: Optional[str] = None  # ISOQUANT_API_KEY
    # Last-resort default chat model. Release 2 (2026-10-13): the base tier is
    # the 'platform_default' row in ai_model_defaults (super-admin portal);
    # this env value only applies when that lookup fails. GLM by default
    # (constants/model_defaults.GLM_DEFAULT); the deploy workflow sets the same.
    llm_default_model: str = os.getenv("LLM_DEFAULT_MODEL", "z-ai/glm-5.3-flash")
    # Failover model when the chosen model fails (ChatLLMClient, call
    # intelligence). Deliberately a DIFFERENT vendor than the GLM default, so a
    # GLM outage never fails over GLM -> GLM (NON_GLM_FALLBACK).
    llm_fallback_model: str = os.getenv("LLM_FALLBACK_MODEL", NON_GLM_FALLBACK)
    # CRM Call Intelligence (call_intelligence_service). Founder decision
    # 2026-09-11: on by default for every AI-agent call at no extra charge, so
    # the per-call cost has to be near zero. Measured on OpenRouter against a
    # real 209 s Hindi call: GLM-5.3-flash ~$0.0004 per call for the analysis;
    # for transcription, whisper-large-v3-turbo ($0.0002/min) locked onto the
    # English screener in the first 30 s and rendered the whole Hindi call as
    # garbled English (with or without language=hi), whisper-large-v3 dropped
    # sentences, gpt-4o-mini-transcribe ($0.0017/min) was clean Devanagari with
    # code-switching intact — so that is the default. Both overridable.
    call_intel_llm_model: str = os.getenv("CALL_INTEL_LLM_MODEL", "z-ai/glm-5.3-flash")
    call_intel_stt_model: str = os.getenv("CALL_INTEL_STT_MODEL", "openai/gpt-4o-mini-transcribe")
    # "openrouter" (default) | "render" — the render worker stays as the fallback
    # when OpenRouter transcription fails and RENDER_SERVER_URL is configured.
    call_intel_stt_backend: str = os.getenv("CALL_INTEL_STT_BACKEND", "openrouter")
    # AI-agent calls already carry a speaker-labelled transcript from the call's own
    # live speech recognition (ai_call_result.transcript), and that one is used:
    # transcribing the recording costs money for the same words and has no speaker
    # turns. On by default; "false" sends every call through recording transcription.
    call_intel_use_live_transcript: bool = os.getenv(
        "CALL_INTEL_USE_LIVE_TRANSCRIPT", "true").strip().lower() not in ("false", "0", "no", "off")
    # NOTE: the deploy workflow (docker-publish-ai-service.yml) re-applies
    # LLM_DEFAULT_MODEL / LLM_FALLBACK_MODEL on every deploy; change them there.
    #
    # Suppress provider-side "reasoning" tokens on chat completions. Reasoning
    # models otherwise spend hundreds of hidden output tokens before answering,
    # which is wasted on this workload: the median learner message is 23
    # characters and the bulk of traffic is greetings, "yes"/"idk" and quiz
    # acknowledgements. Measured on one real student question with
    # qwen/qwen3.7-flash: reasoning on = 6.9s and 1,358 completion tokens;
    # reasoning off = 1.7s and 180 tokens, for the same quality of reply.
    # Verified accepted (and NOT suppressing tool calls) on gemini-2.5-flash,
    # qwen3.7-flash and gpt-5.6-luna, streaming and non-streaming.
    llm_disable_reasoning: bool = os.getenv("LLM_DISABLE_REASONING", "true").lower() == "true"
    # Other models we've validated:
    # - google/gemini-2.5-pro
    # - openai/gpt-4o
    # - openai/gpt-4o-mini
    # Free-tier (low quality on structured HTML output, kept as last-resort fallback only):
    # - xiaomi/mimo-v2-flash:free
    # - mistralai/devstral-2512:free
    # - nvidia/nemotron-3-nano-30b-a3b:free
    llm_timeout_seconds: float = 60.0

    # S3 Configuration (for generated course images and AI videos)
    # Uses same config as media-service
    s3_aws_access_key: Optional[str] = None
    s3_aws_access_secret: Optional[str] = None
    s3_aws_region: Optional[str] = None
    aws_bucket_name: Optional[str] = None
    
    # AWS Configuration (alternative naming from media-service)
    aws_access_key: Optional[str] = None
    aws_secret_key: Optional[str] = None
    aws_region: str = "ap-south-1"
    aws_s3_public_bucket: Optional[str] = None

    # CloudFront distribution fronting the bucket ai_service uploads to
    # (CDN_PUBLIC_BASE_URL). When set, newly emitted media URLs use this host
    # instead of https://{bucket}.s3.amazonaws.com. Leave unset until a
    # distribution actually fronts aws_bucket_name — the Java-side distribution
    # currently fronts only the *-public bucket.
    cdn_public_base_url: Optional[str] = None

    # Google Generative AI Configuration (for Gemini image generation)
    gemini_api_key: Optional[str] = None

    # MathPix (PDF → Markdown/HTML conversion for question generation).
    # Credentials come from the environment only (MATHPIX_APP_ID / MATHPIX_APP_KEY).
    mathpix_app_id: str = os.getenv("MATHPIX_APP_ID", "")
    mathpix_app_key: str = os.getenv("MATHPIX_APP_KEY", "")
    # docconverter.pro (DOCX → HTML). Token fetched at runtime if not set.
    docconverter_base_url: str = os.getenv("DOCCONVERTER_BASE_URL", "https://api.docconverter.pro")

    # RunPod Configuration (legacy PiP avatar via EchoMimic)
    runpod_api_key: Optional[str] = None
    runpod_endpoint_id: Optional[str] = None

    # fal.ai Configuration (per-shot host-avatar talking-head video).
    # Used by app/services/fal_avatar_client.py when request.host.type == "avatar".
    # Supported custom-avatar models (see schemas/video_generation.py::AvatarModelLiteral
    # for the source of truth): fal-ai/flashtalk, fal-ai/kling-video/ai-avatar/v2/{standard,pro},
    # fal-ai/heygen/avatar4/image-to-video, veed/fabric-1.0. Plus the built-in
    # catalog routes argil/avatars/audio-to-video and veed/avatars/audio-to-video.
    fal_api_key: Optional[str] = None

    # YouTube API Configuration
    youtube_api_key: Optional[str] = None

    # YouTube captions through a proxy (services/youtube_captions). Secrets: set
    # only in the k8s secret (vacademy-secrets), never in code or platform settings.
    # YT_CAPTIONS_PROXY = webshare | generic | off (default off).
    yt_captions_proxy: Optional[str] = None
    webshare_proxy_username: Optional[str] = None        # Webshare Rotating Residential
    webshare_proxy_password: Optional[str] = None
    yt_captions_proxy_http_url: Optional[str] = None     # generic mode; URLs carry credentials
    yt_captions_proxy_https_url: Optional[str] = None
    supadata_api_key: Optional[str] = None               # secondary caption provider

    # Sarvam AI Configuration (for Indian-language STT/TTS)
    sarvam_api_key: str = ""

    # Pexels API Configuration (comma-separated keys for round-robin rotation)
    pexels_api_keys: str = ""

    # Pixabay API Configuration (comma-separated keys for round-robin rotation)
    pixabay_api_keys: str = ""

    # Serper API Configuration (Google Image / Video / Web search; comma-separated
    # keys for round-robin rotation). Used by news_recap and other videos that
    # need real photos of named entities (people, places, brands, events).
    serper_api_keys: str = ""
    # Google Search Console for website blog engines: the JSON key (raw or base64) of the platform's service
    # account. Each website owner adds its client_email as a Restricted user of their Search Console property.
    search_console_service_account_json: Optional[str] = None

    # Parallel Search API (api.parallel.ai/v1/search) for the Lead Agent's buying-signal,
    # keyword and decision-maker searches. Env: PARALLEL_API_KEY.
    parallel_api_key: str = ""

    # Render Worker (dedicated Hetzner server for video rendering)
    render_server_url: str = os.getenv("RENDER_SERVER_URL", "")
    render_server_key: str = os.getenv("RENDER_SERVER_KEY", "")
    # Public URL of THIS AI service (used as the callback target the render
    # worker POSTs progress/completion to). Defaults to the stage gateway so
    # production-like deployments work out of the box; override in prod /
    # dev with AI_SERVICE_PUBLIC_URL. Empty string disables push entirely.
    ai_service_public_url: str = os.getenv(
        "AI_SERVICE_PUBLIC_URL", "https://backend-stage.vacademy.io/"
    )

    # Internal Auth Configuration
    client_name: str = os.getenv("CLIENT_NAME", "ai_service")
    client_secret: Optional[str] = os.getenv("CLIENT_SECRET")
    auth_service_base_url: str = os.getenv("AUTH_SERVICE_BASE_URL", "http://auth-service:8071")
    # admin_core_service base URL — used by the Vacademy Assistant's data tools
    # (the learner list via the caller's JWT; student-360 via internal HMAC headers).
    admin_core_service_base_url: str = os.getenv(
        "ADMIN_CORE_SERVICE_BASE_URL", "http://admin-core-service:8072"
    )
    # media_service base URL — used by migrated file-dependent features (lecture
    # feedback, question-from-pdf/audio/image) to resolve a media fileId to a
    # presigned S3 URL via /media-service/internal/get-url/id. media_service
    # permanently owns file storage.
    media_server_base_url: str = os.getenv("MEDIA_SERVER_BASE_URL", "http://media-service:8075")
    # assessment_service base URL — used by the migrated AI evaluation tool to
    # fetch assessment metadata (questions + per-question marking rubric) via the
    # internal HMAC-gated endpoint /assessment-service/internal/evaluation-tool/
    # metadata/{assessmentId}. Authenticated with client_name + client_secret
    # (clientName / Signature headers), same scheme media_service used.
    assessment_service_base_url: str = os.getenv("ASSESSMENT_SERVICE_BASE_URL", "http://assessment-service:8074")
    # notification_service base URL — used by the Vacademy Assistant's
    # announcement tools (send via confirm-card, list planned/past).
    notification_service_base_url: str = os.getenv(
        "NOTIFICATION_SERVICE_BASE_URL", "http://notification-service:8076"
    )
    # community_service base URL: the Vacademy Assistant reads the Assist Dock's
    # training videos and webinar recordings there, to suggest related videos.
    community_service_base_url: str = os.getenv(
        "COMMUNITY_SERVICE_BASE_URL", "http://community-service:8073"
    )

    # JWT Configuration (Shared with Java services)
    # Read from JWT_SECRET_KEY (same value as common_service JwtService). There is
    # no built-in value: unset or blank means a random key for this process, and
    # create_app() refuses to start that way unless SECURITY_JWT_ALLOW_EPHEMERAL_KEY
    # is true (local development).
    jwt_secret_key: str = (os.getenv("JWT_SECRET_KEY") or "").strip() or _EPHEMERAL_JWT_SECRET
    # Optional second key, accepted for verification only (never for signing), same as
    # common_service JwtService. Unset = one key. Lets JWT_SECRET_KEY change without signing
    # anyone out.
    jwt_secret_key_previous: str = os.getenv("JWT_SECRET_KEY_PREVIOUS", "").strip()
    # Further keys accepted for verification only, comma-separated: deployments that sign with
    # their own key and use this ai_service. Unset = none.
    jwt_secret_key_accept: str = os.getenv("JWT_SECRET_KEY_ACCEPT", "").strip()
    jwt_algorithm: str = "HS256"
    # Whether tokens that verify only with the old (pre-rotation) key, configured as
    # JWT_SECRET_KEY_PREVIOUS or in JWT_SECRET_KEY_ACCEPT, are still accepted. Default
    # true; each use logs JWT_LEGACY_KEY_ACCEPTED. Same setting as
    # security.jwt.accept-legacy-key on the Java services.
    jwt_accept_legacy_key: bool = _env_flag("SECURITY_JWT_ACCEPT_LEGACY_KEY", True)
    # accept | log | refuse, as security.jwt.legacy-key-mode on the Java services: accept =
    # accepted without a per-use line, log = accepted with JWT_LEGACY_KEY_ACCEPTED (default),
    # refuse = rejected with JWT_LEGACY_KEY_REFUSED. Blank = follow
    # SECURITY_JWT_ACCEPT_LEGACY_KEY (true = log, false = refuse).
    jwt_legacy_key_mode: str = os.getenv("SECURITY_JWT_LEGACY_KEY_MODE", "").strip().lower()
    # log | enforce (AI_TOKEN_TEXT_MODE). A token is issued as three parts in the URL-safe
    # alphabet joined by dots. For one that verifies but arrives written another way (a
    # padding character after it, or the scheme word repeated in the Authorization header):
    # log = a valid token, and TOKEN_TEXT_NOT_EXACT is written at most once per user and hour
    # for each of the two (default); enforce = not a valid token. Only "enforce" enforces, see
    # token_text_mode. The mode in use is logged at startup.
    ai_token_text_mode: str = os.getenv("AI_TOKEN_TEXT_MODE", "log")
    # log | enforce (AI_TOKEN_KIND_MODE). A person signs in with an access token: a verified
    # token that carries the `authorities` claim as a JSON object (security.is_access_token).
    # For any other token that verifies (a refresh token, say): log = it signs its user in,
    # and AI_TOKEN_KIND_NOT_ACCESS is written at most once per user and hour (default);
    # enforce = not a valid token. Only "enforce" enforces; the mode in use is logged at
    # startup.
    ai_token_kind_mode: str = os.getenv("AI_TOKEN_KIND_MODE", "log")

    @field_validator("jwt_secret_key", mode="before")
    @classmethod
    def _blank_jwt_key_is_unset(cls, value):
        # JWT_SECRET_KEY= (empty) must never become an empty HMAC key.
        if value is None or not str(value).strip():
            return _EPHEMERAL_JWT_SECRET
        return str(value).strip()
    # Voice sockets verify any token they are given. Flip this on once every
    # client ships one, and unauthenticated calls are refused outright.
    voice_require_auth: bool = os.getenv("VOICE_REQUIRE_AUTH", "false").lower() == "true"
    chat_require_auth: bool = os.getenv("CHAT_REQUIRE_AUTH", "false").lower() == "true"
    # enforce | log (AI_CHAT_RECORD_MODE), for the learner's own record in the learner chat and
    # its voice calls: name, courses, classes, tests, results, progress, points, a question to
    # their teacher. enforce (default) = read and written only for a caller whose token names
    # the session's learner in the session's institute; everybody else gets the chat without
    # it. log = for every caller. Both write AI_CHAT_RECORD_NOT_CONFIRMED for a turn without
    # such a token. Only "log" logs; the mode in use is logged at startup.
    ai_chat_record_mode: str = os.getenv("AI_CHAT_RECORD_MODE", "enforce")
    # log | enforce, for the places that read a token without asking auth-service who the
    # caller is (the voice and tutor sockets, the learner chatbot, own keys and usage, the
    # site assistant, and the routes of core/caller_rules.py): what a login that was ended
    # before its token ran out (logout, password change, "log out everywhere") gets. log
    # (default) = served, with AI_ENDED_LOGIN_TOKEN written; enforce = answered like a token
    # that is not valid. Anything else reads as log. Set AI_TOKEN_KIND_MODE to enforce before
    # this one or together with it: the token a login is renewed with carries no key of that
    # login, so this check does not know it as ended. Needs CLIENT_SECRET, without which
    # auth-service is not asked.
    ai_ended_login_check_mode: str = os.getenv("AI_ENDED_LOGIN_CHECK_MODE", "log").strip().lower()
    # log | enforce, for the routes that act on the institute in their path, query or body
    # (institute API keys, model keys, credits, limits, plans). log (default) = auth-service is
    # asked about the institute of the clientId header and the roles are those of the token,
    # with AI_INSTITUTE_HEADER_DIFFERS and AI_ROLE_NOT_LIVE written; enforce = it is asked about
    # the institute the route acts on, and only roles held there now count. Only "enforce"
    # enforces; the mode in use is logged at startup. See core/institute_pin.py.
    ai_institute_pin_mode: str = os.getenv("AI_INSTITUTE_PIN_MODE", "log")
    jwt_token_expiry_minutes: int = 43200  # 30 days in minutes (matching Java 2592000000ms)

    # Internal service-to-service auth.
    # Used by admin_core_service when calling /credits/v1/internal/* endpoints
    # (credit-pack purchase fulfillment from the Razorpay webhook handler).
    # Compared in constant time inside require_internal_service_token().
    # MUST be set in production; if unset, the internal endpoints reject all
    # requests (no implicit fallback).
    internal_service_token: Optional[str] = os.getenv("INTERNAL_SERVICE_TOKEN")
    # Further values accepted while the token is being changed (app/core/service_token.py).
    internal_service_token_accept: Optional[str] = os.getenv("INTERNAL_SERVICE_TOKEN_ACCEPT")

    # Platform staff allowed on /super-admin/v1/* and the other global writes
    # (credit rate, credit grants, model registry): comma-separated auth user ids,
    # compared exactly with the caller's user id. Ids, not usernames: a username
    # can be renamed by its owner (and case-varied), an id cannot. Same people as
    # the health-check portal's PORTAL_ALLOWED_USERS. Unset = nobody (fail closed).
    super_admin_user_ids: Optional[str] = os.getenv("SUPER_ADMIN_USER_IDS")

    # AI video keys (X-Institute-Key) made before this moment are refused, and the portal makes a
    # new one in their place. ISO date and time, UTC when it names no zone. Unset = no cut-off.
    video_keys_valid_from: Optional[datetime] = None

    # ── MCP server (Model Context Protocol) ────────────────────────────────
    # ON by default. The real access control is per-institute
    # (MCP_SERVER_SETTING: enabled + role allow-list, learners never) and is
    # re-checked on every request, so the endpoint merely existing grants nobody
    # anything: an un-opted-in institute is refused, and an unauthenticated
    # caller gets a 401. A global switch on top of that bought no safety and only
    # made the server depend on a deploy-time variable, so it defaults on and
    # exists purely as an emergency kill switch (set MCP_SERVER_ENABLED=false).
    mcp_server_enabled: bool = os.getenv("MCP_SERVER_ENABLED", "true").lower() == "true"
    # Public URL of the MCP endpoint. It is BOTH the OAuth issuer and the RFC 8707
    # resource identifier, so it must be the externally reachable URL and must be
    # HTTPS (the SDK exempts localhost for local development).
    mcp_issuer_url: str = os.getenv(
        "MCP_ISSUER_URL",
        f"{os.getenv('AI_SERVICE_PUBLIC_URL', 'https://backend-stage.vacademy.io/').rstrip('/')}/ai-service/mcp",
    )
    # Where the browser is sent to log in and approve a connection.
    admin_dashboard_url: str = os.getenv("ADMIN_DASHBOARD_URL", "https://dash.vacademy.io")
    # Default learner-portal origin for institutes without their own domain
    # (institutes.learner_portal_base_url). Catalogue sites are served there.
    learner_dashboard_url: str = os.getenv("LEARNER_DASHBOARD_URL", "https://learner.vacademy.io")
    # Encrypts the platform tokens stored against each grant. Prefer a dedicated
    # key (generate: Fernet.generate_key()). Falls back to another server-side
    # secret so the MCP server does not need a deploy-time variable to come up —
    # see resolve_mcp_encryption_key(), which is what the code actually uses.
    mcp_token_encryption_key: Optional[str] = os.getenv("MCP_TOKEN_ENCRYPTION_KEY")
    mcp_access_token_ttl_seconds: int = int(os.getenv("MCP_ACCESS_TOKEN_TTL_SECONDS", "3600"))
    mcp_refresh_token_ttl_seconds: int = int(os.getenv("MCP_REFRESH_TOKEN_TTL_SECONDS", str(30 * 24 * 3600)))
    # A parked /authorize request: long enough to log in, short enough to matter.
    mcp_auth_txn_ttl_seconds: int = int(os.getenv("MCP_AUTH_TXN_TTL_SECONDS", "900"))
    # An issued authorization code. OAuth 2.1 recommends a maximum of 10 minutes.
    mcp_auth_code_ttl_seconds: int = int(os.getenv("MCP_AUTH_CODE_TTL_SECONDS", "300"))
    # Tool calls running at once, per pod. 0 turns off both the gate and the edge guard.
    mcp_max_tool_calls_per_pod: int = int(os.getenv("MCP_MAX_TOOL_CALLS_PER_POD", "4"))
    mcp_max_tool_calls_per_institute: int = int(os.getenv("MCP_MAX_TOOL_CALLS_PER_INSTITUTE", "3"))
    # How long a call over a limit waits for a slot, and how many may wait.
    mcp_gate_max_wait_s: float = float(os.getenv("MCP_GATE_MAX_WAIT_S", "5"))
    mcp_gate_waiters_per_institute: int = int(os.getenv("MCP_GATE_WAITERS_PER_INSTITUTE", "3"))
    mcp_gate_waiters_per_pod: int = int(os.getenv("MCP_GATE_WAITERS_PER_POD", "8"))
    # Main-pool connections a tool call may not take, left for the rest of the service.
    mcp_pool_reserve: int = int(os.getenv("MCP_POOL_RESERVE", "2"))
    # Runs the CRM read tools, tool listings, the bearer token check and the OAuth database work on
    # their own threads and engine. Off, or with the pod limit at 0, all of that stays on the main event loop.
    mcp_off_loop_enabled: bool = os.getenv("MCP_OFF_LOOP_ENABLED", "true").lower() == "true"

    model_config = SettingsConfigDict(env_file=None, extra="ignore")

    def mcp_lane_connections(self) -> int:
        """The MCP engine's pool: one connection per worker thread, so a worker never waits for one."""
        return self.mcp_max_tool_calls_per_pod + MCP_CONTROL_WORKERS + MCP_VERIFY_WORKERS + MCP_OAUTH_WORKERS

    def resolve_mcp_encryption_key(self) -> str:
        """
        The secret used to encrypt stored platform tokens.

        Prefers a dedicated MCP_TOKEN_ENCRYPTION_KEY. When none is set, falls
        back to another secret this service already holds, so the MCP server
        comes up without a deploy-time variable — the alternative was refusing
        to mount, which made the feature depend on config that not every deploy
        path can set.

        The fallbacks are deliberately server-side secrets that are always
        present and never leave the cluster. TokenCipher stretches whatever it
        gets through SHA-256, so a passphrase-shaped value is fine. Key
        separation is still better practice: set MCP_TOKEN_ENCRYPTION_KEY in
        production so rotating the JWT secret does not also invalidate every
        stored MCP grant.
        """
        for candidate in (self.mcp_token_encryption_key, self.internal_service_token, self.jwt_secret_key):
            if candidate:
                return candidate
        # Unreachable in practice: jwt_secret_key is never empty.
        raise ValueError("No secret available to encrypt MCP platform tokens.")

    def previous_mcp_encryption_keys(self) -> list[str]:
        """Keys stored tokens may still be encrypted with; read-only, never used to write."""
        from .core.service_token import accepted_extras

        current = self.resolve_mcp_encryption_key()
        return [k for k in (self.internal_service_token, *accepted_extras(self)) if k and k != current]

    def build_sqlalchemy_url(self) -> str:
        """
        Derive the SQLAlchemy URL to connect to Postgres.
        Priority:
          1) self.database_url (already in sqlalchemy format)
          2) Build from discrete DB_* variables
          3) Convert from JDBC ADMIN_CORE_SERVICE_DB_URL if present
        """
        if self.database_url:
            return self.database_url

        # Build from discrete parts
        if self.db_host and self.db_name and self.db_username is not None:
            password_part = f":{self.db_password}" if self.db_password else ""
            return f"postgresql+psycopg://{self.db_username}{password_part}@{self.db_host}:{self.db_port}/{self.db_name}"

        # Convert from JDBC
        if self.admin_core_jdbc_url:
            # Example JDBC: jdbc:postgresql://host:5432/dbname?sslmode=disable&currentSchema=my_schema
            jdbc = self.admin_core_jdbc_url
            if jdbc.startswith("jdbc:"):
                jdbc = jdbc[len("jdbc:") :]
            # Strip query params for base; capture schema if provided
            base, _, query = jdbc.partition("?")
            # base now like postgresql://host:port/db
            # Convert to sqlalchemy + psycopg URL
            # Username/password may come from env DB_USERNAME/DB_PASSWORD
            user = self.db_username or ""
            pwd = f":{self.db_password}" if self.db_password else ""
            # Ensure protocol is postgresql+psycopg
            base = base.replace("postgresql://", "postgresql+psycopg://")
            url = base
            if user:
                # Insert credentials after protocol
                protocol_sep = "://"
                proto, _, rest = url.partition(protocol_sep)
                url = f"{proto}{protocol_sep}{user}{pwd}@{rest}"
            # Extract schema from query if present
            if query:
                for part in query.split("&"):
                    if part.startswith("currentSchema="):
                        schema = part.split("=", 1)[1]
                        if schema:
                            # Keep schema for later use
                            object.__setattr__(self, "db_schema", schema)
                        break
            return url

        raise ValueError(
            "Database configuration missing. Provide DATABASE_URL, or DB_HOST/DB_NAME/DB_USERNAME, "
            "or ADMIN_CORE_SERVICE_DB_URL plus DB_USERNAME/DB_PASSWORD."
        )


def jwt_key_configured() -> bool:
    return bool((os.getenv("JWT_SECRET_KEY") or "").strip())


def check_jwt_key_at_startup(settings: "Settings") -> None:
    """
    Called by create_app(). Raises (the service does not start) when JWT_SECRET_KEY
    is unset, unless SECURITY_JWT_ALLOW_EPHEMERAL_KEY is true. Logs
    SIGNING_KEY_DEFAULT_IN_USE when the configured key is the old public one, and
    the AI_TOKEN_TEXT_MODE, AI_TOKEN_KIND_MODE, AI_ENDED_LOGIN_CHECK_MODE,
    AI_INSTITUTE_PIN_MODE and AI_CALLER_INSTITUTE_NAMES_MODE in use. Warns when
    AI_ENDED_LOGIN_CHECK_MODE is enforce and CLIENT_SECRET is not set.
    Never logs a key.
    """
    log = logging.getLogger(__name__)
    if not jwt_key_configured():
        if not _env_flag("SECURITY_JWT_ALLOW_EPHEMERAL_KEY", False):
            message = ("JWT_SECRET_KEY is not set for service ai_service. Set it to the platform signing "
                       "key (the same value as the Java services). For local development only, "
                       "SECURITY_JWT_ALLOW_EPHEMERAL_KEY=true starts with a random key for this process.")
            log.error(message)
            raise RuntimeError(message)
        log.warning("JWT_SECRET_KEY is not set; SECURITY_JWT_ALLOW_EPHEMERAL_KEY is on, so service=ai_service "
                    "verifies with a random key made for this process. Platform tokens will not verify.")
    elif is_legacy_jwt_key(settings.jwt_secret_key):
        log.error("SIGNING_KEY_DEFAULT_IN_USE service=ai_service (JWT_SECRET_KEY is the old public key; "
                  "set a new one on every service together).")
    previous = (settings.jwt_secret_key_previous or "").strip()
    accepted = [k.strip() for k in (settings.jwt_secret_key_accept or "").split(",") if k.strip()]
    if any(is_legacy_jwt_key(k) for k in [previous, *accepted]):
        log.warning("The old public key is configured for verification; tokens signed with it are %s on "
                    "service=ai_service (SECURITY_JWT_ACCEPT_LEGACY_KEY=%s).",
                    "refused" if legacy_key_mode(settings) == "refuse" else "accepted",
                    str(settings.jwt_accept_legacy_key).lower())
        log.info("Old-key tokens: SECURITY_JWT_LEGACY_KEY_MODE=%s on service=ai_service.", legacy_key_mode(settings))
    # Only the word "enforce" enforces, so say which mode each switch is in. The first four are
    # settings, read once per process; core/caller_rules.py reads the last one for each request.
    from .core.caller_rules import institute_names_mode
    switches = [(subject, setting.upper(), getattr(settings, setting, ""), mode(settings)) for subject, setting, mode in (
        ("Token text", "ai_token_text_mode", token_text_mode),
        ("Token kind", "ai_token_kind_mode", token_kind_mode),
        ("Ended logins", "ai_ended_login_check_mode", ended_login_check_mode),
        ("Institute of a route", "ai_institute_pin_mode", institute_pin_mode))]
    names_switch = "AI_CALLER_INSTITUTE_NAMES_MODE"
    switches.append(("Institutes a request names", names_switch, os.getenv(names_switch, ""), institute_names_mode()))
    for subject, name, configured, mode_in_use in switches:
        if not isinstance(configured, str) or configured.strip().lower() not in ("", "log", "enforce"):
            log.warning("%s is not one of log|enforce on service=ai_service; using log.", name)
        log.info("%s: %s=%s on service=ai_service.", subject, name, mode_in_use)
    configured = getattr(settings, "ai_chat_record_mode", "")
    if not isinstance(configured, str) or configured.strip().lower() not in ("", "log", "enforce"):
        log.warning("AI_CHAT_RECORD_MODE is not one of enforce|log on service=ai_service; using enforce.")
    log.info("Learner record in chats: AI_CHAT_RECORD_MODE=%s on service=ai_service.", chat_record_mode(settings))
    if ended_login_check_mode(settings) == "enforce" and not settings.client_secret:
        log.warning("AI_ENDED_LOGIN_CHECK_MODE is enforce and CLIENT_SECRET is not set on service=ai_service: "
                    "auth-service is not asked about logins, so none counts as ended.")


@lru_cache(maxsize=1)
def get_settings() -> Settings:
    settings = Settings()
    if not jwt_key_configured():
        logging.getLogger(__name__).warning(
            "JWT_SECRET_KEY is not set: verifying tokens with a random key for this process only."
        )
    elif is_legacy_jwt_key(settings.jwt_secret_key):
        logging.getLogger(__name__).warning(
            "JWT_SECRET_KEY equals the old key that is public; rotate it "
            "(together with common_service)."
        )
    return settings


