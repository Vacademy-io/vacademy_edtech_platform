"""
Service for fetching and parsing institute AI settings.
"""
from __future__ import annotations

import hashlib
import json
import logging
import re
import secrets
import string
from datetime import datetime, timezone
from typing import Any, Dict, List, Optional
from uuid import uuid4

from sqlalchemy import text
from sqlalchemy.orm import Session

from ..config import get_settings

logger = logging.getLogger(__name__)

_KEY_PREFIX = "vac_live_"
_KEY_SHAPE = re.compile(re.escape(_KEY_PREFIX) + r"[A-Za-z0-9]{16,64}")


def _fingerprint(api_key: str) -> str:
    return hashlib.sha256(api_key.encode("utf-8")).hexdigest()


def _hint(api_key: str) -> str:
    """The start and the end of a key: enough to tell two keys apart, not to use one."""
    return f"{api_key[:12]}...{api_key[-4:]}" if len(api_key) > 16 else ""


def _without_key(entry: Dict[str, Any]) -> Dict[str, Any]:
    """A stored entry with the key itself replaced by its fingerprint and hint."""
    api_key = entry.get("key")
    if not api_key:
        return entry
    kept = {name: value for name, value in entry.items() if name != "key"}
    return {**kept, "key_hash": _fingerprint(api_key), "key_hint": _hint(api_key)}


def _works(entry: Dict[str, Any]) -> bool:
    """Active, and made on or after the cut-off date when there is one."""
    if entry.get("status") != "active":
        return False
    valid_from = get_settings().video_keys_valid_from
    if valid_from is None:
        return True
    try:
        return _utc(datetime.fromisoformat(str(entry.get("created_at")))) >= _utc(valid_from)
    except ValueError:
        return False


def _utc(moment: datetime) -> datetime:
    """Stored times carry no zone and are in UTC."""
    return moment if moment.tzinfo else moment.replace(tzinfo=timezone.utc)


def _parsed(setting_json: Any) -> Dict[str, Any]:
    settings = json.loads(setting_json) if isinstance(setting_json, str) and setting_json else setting_json
    return settings or {}


def _stored_keys(settings: Optional[Dict[str, Any]]) -> List[Dict[str, Any]]:
    """The key entries, whichever of the shapes used so far holds them."""
    stored = ((settings or {}).get("setting") or {}).get("VIDEO_API_KEYS") or {}
    if isinstance(stored, dict) and "data" in stored:
        stored = stored["data"]
    if isinstance(stored, dict):
        stored = stored.get("keys")
    return [k for k in stored or [] if isinstance(k, dict)]


class InstituteSettingsService:
    """
    Handles fetching and parsing AI-related settings from the institutes table.
    """
    
    DEFAULT_AI_SETTINGS = {
        "role": "Tutor",
        "assistant_name": "Savir",
        "institute_name": "Vacademy",
        "core_instruction": "You are a helpful tutor assisting students with their doubts.",
        "hard_rules": [
            "Never provide the final answer directly.",
            "Keep responses short and concise unless explaining a complex topic."
        ],
        "adherence_settings": {
            "level": "strict",
            "temperature": 0.5
        },
        "enabled_modes": ["general", "doubt", "practice"],
        "voice_settings": {
            "default_language": "en-IN",
            "default_voice": "shubh"
        }
    }
    
    def __init__(self, db_session: Session):
        self.db = db_session
    
    def get_ai_settings(self, institute_id: str) -> Dict[str, Any]:
        """
        Fetch AI settings for an institute from the setting_json column.
        
        Args:
            institute_id: ID of the institute
            
        Returns:
            Dictionary containing AI settings
        """
        try:
            # Query the institutes table
            stmt = text("""
                SELECT setting_json, name
                FROM institutes
                WHERE id = :institute_id
            """)
            
            result = self.db.execute(stmt, {"institute_id": institute_id})
            row = result.fetchone()
            
            if not row:
                logger.warning(f"Institute {institute_id} not found, using default AI settings")
                return self.DEFAULT_AI_SETTINGS.copy()
            
            setting_json, institute_name = row
            
            # Parse setting_json if it exists
            if setting_json:
                try:
                    settings = json.loads(setting_json) if isinstance(setting_json, str) else setting_json

                    chatbot_setting = settings.get("setting", {}).get("CHATBOT_SETTING", {})
                    
                    ai_settings = chatbot_setting.get("data")
                    
                    # If no data or data is null, use defaults
                    if not ai_settings:
                        logger.warning(f"CHATBOT_SETTING data is empty for institute {institute_id}, using defaults")
                        ai_settings = self.DEFAULT_AI_SETTINGS.copy()
                    
                    # Ensure institute_name is set
                    if "institute_name" not in ai_settings and institute_name:
                        ai_settings["institute_name"] = institute_name
                    
                    return ai_settings
                except (json.JSONDecodeError, TypeError) as e:
                    logger.error(f"Error parsing setting_json for institute {institute_id}: {e}")
            
            # Fallback to default with institute name
            default = self.DEFAULT_AI_SETTINGS.copy()
            if institute_name:
                default["institute_name"] = institute_name
            
            return default
            
        except Exception as e:
            logger.error(f"Error fetching AI settings for institute {institute_id}: {e}")
            return self.DEFAULT_AI_SETTINGS.copy()
    
    def format_rules_for_prompt(self, ai_settings: Dict[str, Any]) -> str:
        """
        Format AI settings into a system prompt string.
        
        Args:
            ai_settings: Dictionary of AI settings
            
        Returns:
            Formatted string for system prompt
        """
        role = ai_settings.get("role", "Tutor")
        assistant_name = ai_settings.get("assistant_name", "TutorBot")
        institute_name = ai_settings.get("institute_name", "Vacademy")
        core_instruction = ai_settings.get("core_instruction", "You are a helpful tutor.")
        hard_rules = ai_settings.get("hard_rules", [])
        adherence_level = ai_settings.get("adherence_settings", {}).get("level", "strict")
        
        rules_text = "\n".join([f"- {rule}" for rule in hard_rules])
        
        prompt = f"""
You are {assistant_name}, a {role} at {institute_name}.

{core_instruction}

IMPORTANT RULES (Adherence Level: {adherence_level.upper()}):
{rules_text}

Follow these rules strictly at all times.
"""
        
        return prompt.strip()
    
    def get_temperature(self, ai_settings: Dict[str, Any]) -> float:
        """
        Extract temperature setting from AI settings.
        
        Args:
            ai_settings: Dictionary of AI settings
            
        Returns:
            Temperature value (default 0.3)
        """
        return ai_settings.get("adherence_settings", {}).get("temperature", 0.3)

    def get_ai_course_settings(self, institute_id: str) -> Dict[str, Any]:
        """
        Get AI course settings for an institute, specifically for course outline generation.

        Args:
            institute_id: ID of the institute

        Returns:
            Dictionary containing AI course settings with AI_COURSE_PROMPT
        """
        try:
            # Query the institutes table for AI_settings
            stmt = text("""
                SELECT setting_json
                FROM institutes
                WHERE id = :institute_id
            """)

            result = self.db.execute(stmt, {"institute_id": institute_id})
            row = result.fetchone()

            if not row or not row[0]:
                return {"AI_COURSE_PROMPT": None}

            setting_json = row[0]
            settings = json.loads(setting_json) if isinstance(setting_json, str) else setting_json

            # Extract AI_settings from the settings (handle SettingDto wrapper format)
            ai_settings_raw = settings.get("setting", {}).get("AI_settings", {})
            # If it has a "data" key, it's in SettingDto wrapper format
            if isinstance(ai_settings_raw.get("data"), dict):
                ai_settings = ai_settings_raw["data"]
            else:
                ai_settings = ai_settings_raw

            return {
                "AI_COURSE_PROMPT": ai_settings.get("AI_COURSE_PROMPT")
            }

        except Exception as e:
            logger.error(f"Error fetching AI course settings for institute {institute_id}: {e}")
            return {"AI_COURSE_PROMPT": None}

    def update_ai_course_settings(self, institute_id: str, ai_course_prompt: Optional[str]) -> Dict[str, Any]:
        """
        Update AI course settings for an institute.

        Args:
            institute_id: ID of the institute
            ai_course_prompt: The AI course prompt to set

        Returns:
            Updated AI course settings
        """
        try:
            # First, get the current settings
            stmt = text("""
                SELECT setting_json
                FROM institutes
                WHERE id = :institute_id
            """)

            result = self.db.execute(stmt, {"institute_id": institute_id})
            row = result.fetchone()

            if not row:
                raise ValueError(f"Institute {institute_id} not found")

            current_settings = {}
            if row[0]:
                current_settings = json.loads(row[0]) if isinstance(row[0], str) else row[0]

            # Ensure the nested structure exists
            if "setting" not in current_settings:
                current_settings["setting"] = {}

            # Use SettingDto wrapper format compatible with Java's InstituteSettingDto
            existing_ai = current_settings["setting"].get("AI_settings", {})
            existing_data = existing_ai.get("data", {}) if isinstance(existing_ai.get("data"), dict) else {}
            existing_data["AI_COURSE_PROMPT"] = ai_course_prompt

            current_settings["setting"]["AI_settings"] = {
                "key": "AI_settings",
                "name": "AI Settings",
                "data": existing_data
            }

            # Update the database
            update_stmt = text("""
                UPDATE institutes
                SET setting_json = :setting_json
                WHERE id = :institute_id
            """)

            self.db.execute(update_stmt, {
                "setting_json": json.dumps(current_settings),
                "institute_id": institute_id
            })

            self.db.commit()

            return {
                "AI_COURSE_PROMPT": ai_course_prompt
            }

        except Exception as e:
            self.db.rollback()
            logger.error(f"Error updating AI course settings for institute {institute_id}: {e}")
            raise


    # ── AI video keys ────────────────────────────────────────────────────────
    # A key is shown once, when it is made. The settings keep its fingerprint and a hint to tell
    # keys apart by, never the key. Entries made before that hold the key itself; they work until
    # the cut-off date (video_keys_valid_from) and lose the key at the next change to the list.

    def generate_api_key(self, institute_id: str, name: str = "Default API Key") -> Dict[str, Any]:
        """
        Make a key for the institute's calls to the AI video API.

        Returns the stored details plus the key itself, which cannot be read again.
        """
        alphabet = string.ascii_letters + string.digits
        api_key = _KEY_PREFIX + "".join(secrets.choice(alphabet) for _ in range(32))
        entry = {
            "id": str(uuid4()),
            "name": name,
            "key_hash": _fingerprint(api_key),
            "key_hint": _hint(api_key),
            "created_at": datetime.utcnow().isoformat(),
            "last_used_at": None,
            "status": "active",
        }
        try:
            settings = self._settings_for_update(institute_id)
            if settings is None:
                raise ValueError("Institute not found")
            self._save_keys(institute_id, settings, _stored_keys(settings) + [entry])
        except Exception as e:
            self.db.rollback()
            logger.error("Could not make a video key for institute %s: %s", institute_id, type(e).__name__)
            raise
        return {**entry, "key": api_key}

    def get_api_keys(self, institute_id: str) -> List[Dict[str, Any]]:
        """The institute's keys that still work, each with its hint in place of the key."""
        try:
            row = self.db.execute(
                text("SELECT setting_json FROM institutes WHERE id = :institute_id"),
                {"institute_id": institute_id},
            ).fetchone()
            keys = _stored_keys(_parsed(row[0])) if row else []
        except Exception as e:
            logger.error("Could not read the video keys of institute %s: %s", institute_id, type(e).__name__)
            return []
        return [
            {
                "id": k.get("id"),
                "name": k.get("name"),
                "key": k.get("key_hint") or _hint(k.get("key") or ""),
                "created_at": k.get("created_at"),
                "last_used_at": k.get("last_used_at"),
                "status": k.get("status"),
            }
            for k in keys
            if _works(k)
        ]

    def revoke_api_key(self, institute_id: str, key_id: str) -> bool:
        """Remove a key; False when the institute has no such key."""
        try:
            settings = self._settings_for_update(institute_id)
            keys = _stored_keys(settings)
            kept = [k for k in keys if k.get("id") != key_id]
            if len(kept) == len(keys):
                self.db.rollback()
                return False
            self._save_keys(institute_id, settings, kept)
            return True
        except Exception as e:
            self.db.rollback()
            logger.error("Could not remove a video key of institute %s: %s", institute_id, type(e).__name__)
            return False

    def validate_api_key(self, api_key: str) -> Optional[str]:
        """The institute a key belongs to, or None when it is unknown, removed or replaced."""
        if not api_key or not _KEY_SHAPE.fullmatch(api_key):
            return None
        fingerprint = _fingerprint(api_key)
        try:
            # A text search finds the row; the entry itself decides.
            rows = self.db.execute(
                text(
                    "SELECT id, setting_json FROM institutes "
                    "WHERE setting_json LIKE :fingerprint OR setting_json LIKE :key"
                ),
                {"fingerprint": f"%{fingerprint}%", "key": f"%{api_key}%"},
            ).fetchall()
            for institute_id, settings in rows:
                for entry in _stored_keys(_parsed(settings)):
                    if (entry.get("key_hash") or _fingerprint(entry.get("key") or "")) != fingerprint:
                        continue
                    if _works(entry):
                        return str(institute_id)
                    logger.warning("VIDEO_KEY_REFUSED institute=%s key_id=%s", institute_id, entry.get("id"))
            return None
        except Exception as e:
            logger.error("Could not check a video key: %s", type(e).__name__)
            return None

    def _settings_for_update(self, institute_id: str) -> Optional[Dict[str, Any]]:
        """The institute's settings, held until the save so that another save at the same time is not lost."""
        row = self.db.execute(
            text("SELECT setting_json FROM institutes WHERE id = :institute_id FOR UPDATE"),
            {"institute_id": institute_id},
        ).fetchone()
        return _parsed(row[0]) if row else None

    def _save_keys(self, institute_id: str, settings: Dict[str, Any], keys: List[Dict[str, Any]]) -> None:
        # The wrapper {key, name, data} is the one Java's InstituteSettingDto reads.
        settings.setdefault("setting", {})["VIDEO_API_KEYS"] = {
            "key": "VIDEO_API_KEYS",
            "name": "Video API Keys",
            "data": {"keys": [_without_key(k) for k in keys]},
        }
        self.db.execute(
            text("UPDATE institutes SET setting_json = :setting_json WHERE id = :institute_id"),
            {"setting_json": json.dumps(settings), "institute_id": institute_id},
        )
        self.db.commit()

    def get_video_branding(self, institute_id: str) -> Dict[str, Any]:
        """
        Get video branding configuration for an institute.
        Returns default Vacademy branding if not configured.
        
        Args:
            institute_id: ID of the institute
            
        Returns:
            Dictionary containing video branding configuration
        """
        # Multi-tenant default — all three sections OFF.
        # The codebase serves multiple institutes and Vacademy branding
        # should NEVER leak into another tenant's video as a default. If
        # Vacademy itself wants the historical look, it can flip these
        # toggles on in its own VIDEO_BRANDING setting; the HTML payloads
        # are kept (off-by-default) for that case. Critically, the merge
        # at lines below preserves user-supplied `enabled` values, so a
        # user setting `enabled: True` with no html doesn't accidentally
        # inherit the Vacademy html from this default.
        DEFAULT_BRANDING = {
            "intro": {
                "enabled": False,
                "duration_seconds": 3.0,
                "html": "<div style='display:flex; flex-direction:column; align-items:center; justify-content:center; width:100%; height:100%; background:linear-gradient(160deg, #ffffff 0%, #f8f8fa 50%, #ffffff 100%);'><h1 style='color:#1a1a1a; font-size:64px; font-family:Inter,sans-serif; font-weight:300; letter-spacing:6px; margin:0; text-transform:uppercase;'>Vacademy</h1><div style='width:48px; height:1px; background:rgba(0,0,0,0.12); margin:20px 0;'></div><p style='color:rgba(0,0,0,0.35); font-size:16px; font-family:Inter,sans-serif; font-weight:400; letter-spacing:3px; text-transform:uppercase;'>Learn Smarter</p></div>"
            },
            "outro": {
                "enabled": False,
                "duration_seconds": 4.0,
                "html": "<div style='display:flex; flex-direction:column; align-items:center; justify-content:center; width:100%; height:100%; background:#ffffff;'><p style='color:rgba(0,0,0,0.4); font-size:15px; font-family:Inter,sans-serif; font-weight:400; letter-spacing:4px; text-transform:uppercase; margin:0 0 24px 0;'>Thank you for watching</p><div style='width:32px; height:1px; background:rgba(0,0,0,0.1); margin:0 0 24px 0;'></div><p style='color:rgba(0,0,0,0.2); font-size:13px; font-family:Inter,sans-serif; font-weight:300; letter-spacing:2px;'>Powered by Vacademy</p></div>"
            },
            "watermark": {
                "enabled": False,
                "position": "top-right",
                "max_width": 200,
                "max_height": 80,
                "margin": 40,
                "opacity": 0.5,
                "html": "<div style='font-family:Inter,sans-serif; font-weight:300; color:rgba(0,0,0,0.2); font-size:14px; letter-spacing:2px; text-align:right;'>vacademy</div>"
            }
        }
        
        try:
            stmt = text("SELECT setting_json FROM institutes WHERE id = :institute_id")
            result = self.db.execute(stmt, {"institute_id": institute_id})
            row = result.fetchone()
            
            if not row or not row[0]:
                return {"branding": DEFAULT_BRANDING, "has_custom_branding": False}
                
            settings = json.loads(row[0]) if isinstance(row[0], str) else row[0]
            branding_raw = settings.get("setting", {}).get("VIDEO_BRANDING")
            # Handle SettingDto wrapper format
            if isinstance(branding_raw, dict) and isinstance(branding_raw.get("data"), dict):
                branding = branding_raw["data"]
            else:
                branding = branding_raw

            if branding:
                # Merge with defaults to ensure all keys exist
                merged = {
                    "intro": {**DEFAULT_BRANDING["intro"], **(branding.get("intro") or {})},
                    "outro": {**DEFAULT_BRANDING["outro"], **(branding.get("outro") or {})},
                    "watermark": {**DEFAULT_BRANDING["watermark"], **(branding.get("watermark") or {})}
                }
                return {"branding": merged, "has_custom_branding": True}
            
            return {"branding": DEFAULT_BRANDING, "has_custom_branding": False}
            
        except Exception as e:
            logger.error(f"Error fetching video branding for institute {institute_id}: {e}")
            return {"branding": DEFAULT_BRANDING, "has_custom_branding": False}

    def update_video_branding(self, institute_id: str, branding: Dict[str, Any]) -> Dict[str, Any]:
        """
        Update video branding configuration for an institute.
        
        Args:
            institute_id: ID of the institute
            branding: Branding configuration dictionary
            
        Returns:
            Updated branding configuration
        """
        try:
            # Get current settings
            stmt = text("SELECT setting_json FROM institutes WHERE id = :institute_id")
            result = self.db.execute(stmt, {"institute_id": institute_id})
            row = result.fetchone()
            
            if not row:
                raise ValueError(f"Institute {institute_id} not found")
            
            current_settings = {}
            if row[0]:
                current_settings = json.loads(row[0]) if isinstance(row[0], str) else row[0]
            
            # Ensure the nested structure exists
            if "setting" not in current_settings:
                current_settings["setting"] = {}
            
            # Use SettingDto wrapper format compatible with Java's InstituteSettingDto
            current_settings["setting"]["VIDEO_BRANDING"] = {
                "key": "VIDEO_BRANDING",
                "name": "Video Branding",
                "data": branding
            }
            
            # Update the database
            update_stmt = text("""
                UPDATE institutes
                SET setting_json = :setting_json
                WHERE id = :institute_id
            """)
            
            self.db.execute(update_stmt, {
                "setting_json": json.dumps(current_settings),
                "institute_id": institute_id
            })
            
            self.db.commit()
            
            return {"branding": branding, "has_custom_branding": True}
            
        except Exception as e:
            self.db.rollback()
            logger.error(f"Error updating video branding for institute {institute_id}: {e}")
            raise


    def get_video_style(self, institute_id: str) -> Dict[str, Any]:
        """
        Get video style configuration for an institute (brand colors, fonts, layout theme).
        Returns defaults if not configured.
        """
        DEFAULT_STYLE = {
            "background_type": "white",
            "primary_color": "#6366f1",
            "heading_font": "Inter",
            "body_font": "Inter",
            "layout_theme": "clean_light",
        }
        try:
            stmt = text("SELECT setting_json FROM institutes WHERE id = :institute_id")
            result = self.db.execute(stmt, {"institute_id": institute_id})
            row = result.fetchone()

            if not row or not row[0]:
                return {"style": DEFAULT_STYLE.copy(), "has_custom_style": False}

            settings = json.loads(row[0]) if isinstance(row[0], str) else row[0]
            style_raw = settings.get("setting", {}).get("VIDEO_STYLE")
            # Handle SettingDto wrapper format
            if isinstance(style_raw, dict) and isinstance(style_raw.get("data"), dict):
                style = style_raw["data"]
            else:
                style = style_raw

            if style:
                merged = {**DEFAULT_STYLE, **style}
                return {"style": merged, "has_custom_style": True}

            return {"style": DEFAULT_STYLE.copy(), "has_custom_style": False}

        except Exception as e:
            logger.error(f"Error fetching video style for institute {institute_id}: {e}")
            return {"style": DEFAULT_STYLE.copy(), "has_custom_style": False}

    def update_video_style(self, institute_id: str, style: Dict[str, Any]) -> Dict[str, Any]:
        """
        Update video style configuration for an institute.
        """
        try:
            stmt = text("SELECT setting_json FROM institutes WHERE id = :institute_id")
            result = self.db.execute(stmt, {"institute_id": institute_id})
            row = result.fetchone()

            if not row:
                raise ValueError(f"Institute {institute_id} not found")

            current_settings = {}
            if row[0]:
                current_settings = json.loads(row[0]) if isinstance(row[0], str) else row[0]

            if "setting" not in current_settings:
                current_settings["setting"] = {}

            # Use SettingDto wrapper format compatible with Java's InstituteSettingDto
            current_settings["setting"]["VIDEO_STYLE"] = {
                "key": "VIDEO_STYLE",
                "name": "Video Style",
                "data": style
            }

            update_stmt = text("""
                UPDATE institutes
                SET setting_json = :setting_json
                WHERE id = :institute_id
            """)
            self.db.execute(update_stmt, {
                "setting_json": json.dumps(current_settings),
                "institute_id": institute_id
            })
            self.db.commit()

            return {"style": style, "has_custom_style": True}

        except Exception as e:
            self.db.rollback()
            logger.error(f"Error updating video style for institute {institute_id}: {e}")
            raise


__all__ = ["InstituteSettingsService"]

