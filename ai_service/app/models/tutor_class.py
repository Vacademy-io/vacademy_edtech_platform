"""Group AI class tables (admin_core Flyway V866).

  tutor_class_setup   what an AI class teaches: one row per live session
                      (the series), written from the schedule screen
  tutor_class         one class that is being, or has been, given: one row
                      per scheduled occurrence, made when the first person
                      comes in
  tutor_class_member  who has a seat in a class (the seat id in the room is
                      random; the name stays here), and their result
  tutor_class_round   each question asked, with the room's answers
  tutor_class_item    (V870) something for the teacher to do that staff wrote
                      on the schedule screen: a topic to teach from a brief,
                      or a quiz. See services/tutor/class_items.py
  tutor_class_timeline,
  tutor_class_recording  (V873) the recording of a class: what it sent to every
                      screen, and the sound and pictures of the people who
                      spoke to it. See services/tutor/group/recording.py
"""
from __future__ import annotations

from datetime import datetime
from uuid import uuid4

from sqlalchemy import BigInteger, Column, DateTime, ForeignKey, Integer, String, Text, UniqueConstraint
from sqlalchemy.dialects.postgresql import JSONB

from .ai_gen_video import Base


def _uuid() -> str:
    return str(uuid4())


class TutorClassSetup(Base):
    __tablename__ = "tutor_class_setup"

    live_session_id = Column(String(255), primary_key=True)
    institute_id = Column(String(255), nullable=False)
    # The lessons taught, in order: slide ids with a ready teaching plan.
    slide_ids_json = Column(JSONB, nullable=False, default=list)
    # The batch whose course the lessons were picked from (its tutor
    # settings give the teacher's name, voice and face).
    package_session_id = Column(String(255), nullable=True)
    language = Column(String(20), nullable=True)
    options_json = Column(JSONB, nullable=False, default=dict)
    created_by_user_id = Column(String(255), nullable=True)
    created_at = Column(DateTime, nullable=False, default=datetime.utcnow)
    updated_at = Column(DateTime, nullable=False, default=datetime.utcnow, onupdate=datetime.utcnow)


class TutorClass(Base):
    __tablename__ = "tutor_class"

    id = Column(String(255), primary_key=True, default=_uuid)
    institute_id = Column(String(255), nullable=False)
    live_session_id = Column(String(255), nullable=False)
    schedule_id = Column(String(255), nullable=False, unique=True)
    title = Column(Text, nullable=True)
    language = Column(String(20), nullable=True)
    # Frozen when the class is made: the lesson versions it teaches, and how
    # (teacher, voice, face, timings). A class never changes under its learners.
    plan_ids_json = Column(JSONB, nullable=False, default=list)
    config_json = Column(JSONB, nullable=False, default=dict)
    room_name = Column(String(120), nullable=False)
    status = Column(String(20), nullable=False, default="WAITING")       # WAITING | LIVE | ENDED
    starts_at = Column(DateTime, nullable=False)                         # UTC
    # Which server is running the conductor, and when it last said so. A
    # class whose server went quiet is picked up by another.
    claimed_by = Column(String(120), nullable=True)
    heartbeat_at = Column(DateTime, nullable=True)
    checkpoint_json = Column(JSONB, nullable=True)
    summary_json = Column(JSONB, nullable=True)
    started_at = Column(DateTime, nullable=True)
    ended_at = Column(DateTime, nullable=True)
    end_reason = Column(String(40), nullable=True)
    minutes_charged = Column(Integer, nullable=False, default=0)
    taught_seconds = Column(Integer, nullable=False, default=0)          # the meter, so another server can carry it on
    created_at = Column(DateTime, nullable=False, default=datetime.utcnow)
    updated_at = Column(DateTime, nullable=False, default=datetime.utcnow, onupdate=datetime.utcnow)


class TutorClassMember(Base):
    __tablename__ = "tutor_class_member"
    __table_args__ = (UniqueConstraint("class_id", "user_id", name="uq_tutor_class_member_user"),
                      UniqueConstraint("class_id", "identity", name="uq_tutor_class_member_identity"))

    id = Column(String(255), primary_key=True, default=_uuid)
    class_id = Column(String(255), ForeignKey("tutor_class.id", ondelete="CASCADE"), nullable=False)
    user_id = Column(String(255), nullable=False)
    identity = Column(String(64), nullable=False)
    name = Column(String(255), nullable=True)
    role = Column(String(20), nullable=False, default="LEARNER")          # LEARNER | STAFF
    joined_at = Column(DateTime, nullable=False, default=datetime.utcnow)
    last_join_at = Column(DateTime, nullable=False, default=datetime.utcnow)
    result_json = Column(JSONB, nullable=True)


class TutorClassRound(Base):
    __tablename__ = "tutor_class_round"
    __table_args__ = (UniqueConstraint("class_id", "round_id", name="uq_tutor_class_round"),)

    id = Column(String(255), primary_key=True, default=_uuid)
    class_id = Column(String(255), ForeignKey("tutor_class.id", ondelete="CASCADE"), nullable=False)
    round_id = Column(String(255), nullable=False)
    record_json = Column(JSONB, nullable=False)
    created_at = Column(DateTime, nullable=False, default=datetime.utcnow)


class TutorClassItem(Base):
    __tablename__ = "tutor_class_item"

    id = Column(String(255), primary_key=True, default=_uuid)
    institute_id = Column(String(255), nullable=False)
    kind = Column(String(20), nullable=False)                             # topic | quiz
    title = Column(Text, nullable=False, default="")
    language = Column(String(20), nullable=False, default="en")
    spec_json = Column(JSONB, nullable=False, default=dict)               # what staff wrote
    parts_json = Column(JSONB, nullable=False, default=dict)              # {revision, parts: [{n, title, notes}]}
    status = Column(String(20), nullable=False, default="DRAFT")          # DRAFT | PREPARING | READY | FAILED | REJECTED
    error = Column(String(400), nullable=True)
    revision = Column(Integer, nullable=False, default=0)
    job_id = Column(String(64), nullable=True)
    created_by_user_id = Column(String(255), nullable=True)
    created_at = Column(DateTime, nullable=False, default=datetime.utcnow)
    updated_at = Column(DateTime, nullable=False, default=datetime.utcnow, onupdate=datetime.utcnow)


class TutorClassTimeline(Base):
    __tablename__ = "tutor_class_timeline"

    id = Column(String(255), primary_key=True, default=_uuid)
    class_id = Column(String(255), ForeignKey("tutor_class.id", ondelete="CASCADE"), nullable=False)
    from_ms = Column(BigInteger, nullable=False)
    to_ms = Column(BigInteger, nullable=False)
    events_json = Column(JSONB, nullable=False)
    created_at = Column(DateTime, nullable=False, default=datetime.utcnow)


class TutorClassRecording(Base):
    __tablename__ = "tutor_class_recording"

    id = Column(String(255), primary_key=True, default=_uuid)
    class_id = Column(String(255), ForeignKey("tutor_class.id", ondelete="CASCADE"), nullable=False)
    kind = Column(String(20), nullable=False)                             # speaker_voice | guest_voice | camera | screen
    status = Column(String(20), nullable=False, default="READY")          # RECORDING | READY | FAILED
    from_ms = Column(BigInteger, nullable=False)
    to_ms = Column(BigInteger, nullable=True)
    file_key = Column(String(400), nullable=False)
    mime = Column(String(60), nullable=False)
    bytes = Column(BigInteger, nullable=True)
    source_id = Column(String(120), nullable=True)
    created_at = Column(DateTime, nullable=False, default=datetime.utcnow)


__all__ = ["TutorClass", "TutorClassItem", "TutorClassMember", "TutorClassRecording",
           "TutorClassRound", "TutorClassSetup", "TutorClassTimeline"]
