"""Require fresh Gradle JUnit evidence from every committed baseline suite."""

import argparse
from datetime import datetime
from pathlib import Path
from xml.etree import ElementTree


# Review changes to this baseline alongside the tests they affect.
BASELINE = {
    "android": {
        "cl.duoc.deepsource.data.firebase.FirebasePolicyTest": 3,
        "cl.duoc.deepsource.data.local.LegacyRoomMigrationTest": 1,
        "cl.duoc.deepsource.data.remote.EndpointLeaseTest": 13,
        "cl.duoc.deepsource.data.remote.NetworkTest": 2,
        "cl.duoc.deepsource.data.repository.LocalPersistenceTest": 9,
        "cl.duoc.deepsource.data.repository.WorklogSyncTest": 7,
        "cl.duoc.deepsource.data.repository.WorklogWorkerPolicyTest": 2,
        "cl.duoc.deepsource.domain.BusinessRulesTest": 3,
        "cl.duoc.deepsource.domain.model.RegistrationValidationTest": 3,
        "cl.duoc.deepsource.navigation.NavigationFlowsTest": 5,
        "cl.duoc.deepsource.notification.TimeEntryNotifierTest": 2,
        "cl.duoc.deepsource.ui.viewmodel.AdminManagementViewModelTest": 4,
        "cl.duoc.deepsource.ui.viewmodel.AuthFormTest": 6,
        "cl.duoc.deepsource.ui.viewmodel.UiStateTest": 7,
        "cl.duoc.deepsource.ui.viewmodel.WorkspaceErrorsTest": 1,
        "cl.duoc.deepsource.ui.viewmodel.WorkspaceSessionTest": 2,
        "cl.duoc.deepsource.widget.WidgetFlowsTest": 7,
    },
    "projects": {
        "cl.duoc.deepsource.projects.ProjectCrudTest": 5,
        "cl.duoc.deepsource.security.SecurityControlsTest": 7,
    },
    "tasks": {"cl.duoc.deepsource.tasks.TaskCrudTest": 4},
}


def read_suite(path: Path, started: float) -> tuple[str, int]:
    if path.is_symlink() or path.stat().st_mtime < started:
        raise ValueError(f"{path.name}: informe antiguo o enlace simbólico")
    suite = ElementTree.parse(path).getroot()
    if suite.tag != "testsuite" or not suite.get("name"):
        raise ValueError(f"{path.name}: suite JUnit inválida")
    timestamp = datetime.fromisoformat(suite.get("timestamp", ""))
    if timestamp.tzinfo is None or timestamp.timestamp() < started - 0.001:
        raise ValueError(f"{path.name}: ejecución anterior al inicio de la tarea")
    counts = {key: int(suite.attrib[key]) for key in ("tests", "failures", "errors", "skipped")}
    cases = suite.findall("testcase")
    if counts["tests"] != len(cases) or not cases:
        raise ValueError(f"{path.name}: conteo JUnit vacío o inconsistente")
    case_names = {case.get("name") for case in cases}
    if None in case_names or "" in case_names or len(case_names) != len(cases):
        raise ValueError(f"{path.name}: casos sin nombre o duplicados")
    if any(counts[key] for key in ("failures", "errors", "skipped")) or any(
        case.find(tag) is not None for case in cases for tag in ("failure", "error", "skipped")
    ):
        raise ValueError(f"{path.name}: hay pruebas omitidas, fallidas o con errores")
    return suite.attrib["name"], len(cases)


def verify(module: str, directory: Path, marker: Path) -> int:
    if not marker.is_file() or marker.is_symlink():
        raise ValueError("falta el marcador de inicio")
    started = marker.stat().st_mtime
    seen = {}
    for report in sorted(directory.glob("TEST-*.xml")):
        suite, count = read_suite(report, started)
        if suite in seen:
            raise ValueError(f"suite duplicada: {suite}")
        seen[suite] = count
    for suite, minimum in BASELINE[module].items():
        if seen.get(suite, 0) < minimum:
            raise ValueError(f"{suite}: se esperaban al menos {minimum} casos ejecutados")
    return sum(seen.values())


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("module", choices=BASELINE)
    parser.add_argument("directory", type=Path)
    parser.add_argument("marker", type=Path)
    args = parser.parse_args()
    try:
        cases = verify(args.module, args.directory, args.marker)
    except (OSError, ValueError, KeyError, ElementTree.ParseError) as error:
        parser.exit(1, f"JUnit {args.module}: {error}\n")
    print(f"OK: JUnit {args.module}, {cases} pruebas aprobadas")


if __name__ == "__main__":
    main()
