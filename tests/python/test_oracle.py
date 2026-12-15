# SPDX-License-Identifier: Apache-2.0
"""The analytic oracle `src/aml2pmif/oracle.py` (FR-016, FR-024, user story 3).

The oracle reads the PMIF XMI with lxml only; the expected values are computed by hand from
data-model.md §Analytic oracle.
"""

import pytest

from aml2pmif import oracle, paths
from aml2pmif.runner import validate

FIXTURES = paths.REPO_ROOT / "tests" / "fixtures" / "pmif"

PPU_SERVERS = ["Stack", "Crane", "Stamp", "Conveyor", "MT Ramp", "PWT Ramp", "PBT Ramp"]
PPU_U = [0.200, 0.420, 0.200, 0.400, 0.200, 0.150, 0.150]
PPU_X = [0.050, 0.070, 0.020, 0.050, 0.020, 0.015, 0.015]


def test_ppu_utilization_and_throughput_in_pmif_server_order(ppu_pmif):
    # data-model.md §PPU expected PMIF content, "Oracle" line.
    loads = oracle.analyze(ppu_pmif)
    assert [load.name for load in loads] == PPU_SERVERS
    assert [load.utilization for load in loads] == pytest.approx(PPU_U, abs=1e-12)
    assert [load.throughput for load in loads] == pytest.approx(PPU_X, abs=1e-12)


def test_ppu_is_not_saturated(ppu_pmif):
    assert [load.name for load in oracle.check_saturation(ppu_pmif)] == PPU_SERVERS


def test_mm1():
    # tests/fixtures/pmif/mm1.xmi: lambda = 0.5, S = 1, V = 1.
    [load] = oracle.analyze(FIXTURES / "mm1.xmi")
    assert load.name == "Q1"
    assert load.utilization == pytest.approx(0.5, abs=1e-12)
    assert load.throughput == pytest.approx(0.5, abs=1e-12)


def test_two_class_hand_values():
    # A: lambda 0.1, V 2 / S 1.5 at Q1, V 2 / S 2.0 at Q2; B: lambda 0.2, V 1 / S 1.0 at Q1 only.
    # Q1: U = 0.1*2*1.5 + 0.2*1*1.0 = 0.5, X = 0.1*2 + 0.2*1 = 0.4.
    # Q2 (not visited by B, which contributes 0): U = 0.1*2*2.0 = 0.4, X = 0.1*2 = 0.2.
    loads = oracle.analyze(FIXTURES / "two-class.xmi")
    assert [load.name for load in loads] == ["Q1", "Q2"]
    assert [load.utilization for load in loads] == pytest.approx([0.5, 0.4], abs=1e-12)
    assert [load.throughput for load in loads] == pytest.approx([0.4, 0.2], abs=1e-12)


def test_saturated_model_raises_naming_the_server():
    # US3 scenario 4, FR-016: Q1 has U = 0.5, Q2 has U = 0.5 * 2.5 = 1.25.
    with pytest.raises(oracle.SaturationError) as info:
        oracle.check_saturation(FIXTURES / "saturated.xmi")
    assert str(info.value) == "server 'Q2' saturated: analytic utilization 1.2500 >= 1"
    assert info.value.server == "Q2"
    assert info.value.utilization == pytest.approx(1.25, abs=1e-12)


def test_utilization_exactly_one_is_saturated(tmp_path):
    text = (FIXTURES / "mm1.xmi").read_text(encoding="utf-8")
    edited = text.replace("<arrivalParameters>0.5<", "<arrivalParameters>1.0<")
    assert edited != text
    model = tmp_path / "u1.xmi"
    model.write_text(edited, encoding="utf-8")
    with pytest.raises(oracle.SaturationError, match=r"^server 'Q1' saturated: analytic "
                       r"utilization 1\.0000 >= 1$"):
        oracle.check_saturation(model)


def test_dangling_reference_is_an_oracle_error(tmp_path):
    text = (FIXTURES / "mm1.xmi").read_text(encoding="utf-8")
    edited = text.replace('server="//@nodes.1"', 'server="//@nodes.7"')
    assert edited != text
    model = tmp_path / "dangling.xmi"
    model.write_text(edited, encoding="utf-8")
    with pytest.raises(oracle.OracleError, match="//@nodes.7"):
        oracle.analyze(model)


@pytest.mark.parametrize("name", ["saturated.xmi", "two-class.xmi"])
def test_fixtures_conform_to_the_pmif_metamodel(runner_jar, tmp_path, name):
    result = validate(FIXTURES / name, paths.PMIF_ECORE, tmp_path / "java-tmp")
    assert result.stdout.strip() == "OK"


@pytest.mark.parametrize("value", ["NaN", "INF", "-0.5"])
def test_non_finite_or_negative_value_is_an_oracle_error(tmp_path, value):
    # NaN would make `U >= 1` false and let a model through check_saturation unchecked.
    text = (FIXTURES / "mm1.xmi").read_text(encoding="utf-8")
    edited = text.replace('serviceTime="1.0"', f'serviceTime="{value}"')
    assert edited != text
    model = tmp_path / "bad-value.xmi"
    model.write_text(edited, encoding="utf-8")
    with pytest.raises(oracle.OracleError, match="serviceTime"):
        oracle.check_saturation(model)
