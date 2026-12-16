"""A pen remark keeps its maths symbols (Circles copy, 2026-12-16: the \u2220 in a geometry remark
was dropped, so "\u2220A+\u2220D=180\u00b0" was written "A+ D=180\u00b0")."""
from app.services.copy_check import annotator as A


def test_maths_symbols_in_a_remark_are_spelled_out_not_dropped():
    out = A._latin1("∠A+∠D=180° needs co-interior angles (AB∥DC)")
    assert out.startswith("angle A+angle D=180°") and "AB || DC" in out
    assert "root 9" in A._latin1("√9") and "^2" in A._latin1("x²")
    assert A._latin1("△OBC ≅ △OCB").split() == ["triangle", "OBC", "congruent", "to", "triangle", "OCB"]
