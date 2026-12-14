import assert from "node:assert/strict";
import { createHash, randomBytes, randomUUID } from "node:crypto";
import { mkdir, readFile, writeFile } from "node:fs/promises";

const projectId = "demo-deepsource";
const emulator = "http://127.0.0.1:" + Number(process.env.DS_TEST_AUTH_PORT ?? 9099);
const auth = emulator + "/identitytoolkit.googleapis.com/v1";
const projects = "http://127.0.0.1:" + Number(process.env.DS_TEST_PROJECTS_PORT ?? 8081) + "/api/v1";
const tasks = "http://127.0.0.1:" + Number(process.env.DS_TEST_TASKS_PORT ?? 8082) + "/api/v1";
const owner = "owner";
const output = process.env.DS_TEST_EVIDENCE_DIR ?? "build/phase2";
const firestore = "http://127.0.0.1:" + Number(process.env.DS_TEST_FIRESTORE_PORT ?? 8080)
    + "/v1/projects/" + projectId + "/databases/(default)/documents";
const pass = "Phase1-" + randomUUID() + "-Aa1";
const key = "?key=emulator-key";

function businessMonday() {
    const calendar = new Intl.DateTimeFormat("en-CA", { timeZone: "America/Santiago",
        year: "numeric", month: "2-digit", day: "2-digit" });
    const monday = new Date(calendar.format(new Date()) + "T00:00:00Z");
    monday.setUTCDate(monday.getUTCDate() - (monday.getUTCDay() + 6) % 7);
    return monday.toISOString().slice(0, 10);
}

async function request(url, { method = "GET", body, token, expect = 200 } = {}) {
    const headers = {};
    if (token) headers.Authorization = "Bearer " + token;
    if (body !== undefined) headers["Content-Type"] = "application/json";
    const response = await fetch(url, {
        method, headers, signal: AbortSignal.timeout(25_000),
        body: body === undefined ? undefined : JSON.stringify(body)
    });
    const text = await response.text();
    const safePath = new URL(url).pathname;
    if (response.status !== expect) {
        let reason = "";
        try { reason = JSON.parse(text).error?.message ?? ""; } catch {}
        assert.equal(response.status, expect, method + " " + safePath + " " + reason);
    }
    return text && response.headers.get("content-type")?.includes("json") ? JSON.parse(text) : null;
}

async function adminUpdate(uid, fields) {
    return request(auth + "/projects/" + projectId + "/accounts:update", {
        method: "POST", token: owner, body: { localId: uid, ...fields }
    });
}

async function login(email, password = pass, expect = 200) {
    return request(auth + "/accounts:signInWithPassword" + key, {
        method: "POST", body: { email, password, returnSecureToken: true }, expect
    });
}

async function code(email, type, idToken) {
    await request(auth + "/accounts:sendOobCode" + key, {
        method: "POST", body: { requestType: type, ...(idToken ? { idToken } : { email }) }
    });
    const { oobCodes } = await request(emulator + "/emulator/v1/projects/" + projectId + "/oobCodes", { token: owner });
    return oobCodes.findLast(item => item.email === email && item.requestType === type).oobCode;
}

async function account(role) {
    const email = (role ?? "pending").toLowerCase().replaceAll("_", "-") + "-" + randomUUID() + "@example.test";
    const initial = await request(auth + "/accounts:signUp" + key, {
        method: "POST", body: { email, password: pass, returnSecureToken: true }
    });
    if (!role) return { ...initial, email };
    const oobCode = await code(email, "VERIFY_EMAIL", initial.idToken);
    await request(auth + "/accounts:update" + key, { method: "POST", body: { oobCode } });
    if (role !== "COLLABORATOR") await adminUpdate(initial.localId, { customAttributes: JSON.stringify({ role }) });
    return { ...(await login(email)), email };
}

async function prepareAndroidFixtures(admin) {
    const project = { client: "Pruebas", description: "Entorno local",
        totalMinutes: 120, iconIndex: 0, isCompleted: false };
    const visible = { ...project, id: "roles-visible-" + randomUUID(), name: "Proyecto compartido por rol" };
    const restricted = { ...project, id: "roles-hidden-" + randomUUID(), name: "Proyecto sin asignación" };
    for (const draft of [visible, restricted]) {
        await request(projects + "/projects", { method: "POST", token: admin.idToken, body: draft, expect: 201 });
    }
    const fixtures = [{ email: admin.email, role: "ADMIN" }];
    for (const role of ["PROJECT_MANAGER", "COLLABORATOR", "SUPERVISOR"]) {
        const user = await account(role);
        await request(projects + "/projects/" + visible.id + "/assignments/" + user.localId, {
            method: "PUT", token: admin.idToken, body: { assigned: true }, expect: 204
        });
        fixtures.push({ email: user.email, role });
    }
    await mkdir(output, { recursive: true });
    await writeFile(output + "/android-test-account.json", JSON.stringify({ email: admin.email, password: pass }));
    await writeFile(output + "/android-role-accounts.json", JSON.stringify({ password: pass, fixtures,
        visibleProjectId: visible.id, restrictedProjectId: restricted.id }));
    console.log("OK: cuatro cuentas de prueba y proyectos sin historial preparados para Android.");
}

async function verifyInitialTaskCreation(admin, otherRoles) {
    const base = { name: "Proyecto con tareas iniciales", client: "Pruebas", description: "Entorno local",
        totalMinutes: 120, iconIndex: 0, isCompleted: false };
    const projectPath = projects + "/projects";
    const submit = (body, token = admin.idToken, expect = 201) =>
        request(projectPath + "/with-initial-tasks", { method: "POST", body, token, expect });
    const readTasks = id => request(tasks + "/projects/" + id + "/tasks?includeArchived=true", { token: admin.idToken });
    const draft = (name, estimatedMinutes) => ({ id: randomUUID(), name, description: "Descripción QA", estimatedMinutes });

    for (const initial of [[], [draft("Una tarea", 60)], [draft("Actividad A", 180), draft("Actividad B", 60)]]) {
        const id = "initial-" + randomUUID();
        const body = { project: { ...base, id }, tasks: initial };
        if (initial.length === 2) {
            for (const person of otherRoles) await submit(body, person.idToken, 403);
            await request(projectPath + "/" + id, { token: admin.idToken, expect: 404 });
            // Both requests carry the same draft. Reversing its order must not change the operation.
            await Promise.all([submit(body), submit({ ...body, tasks: [...initial].reverse() })]);
        } else {
            await submit(body);
            await submit(body);
        }
        const rows = await readTasks(id);
        assert.deepEqual(rows.map(({ id, name, estimatedMinutes }) => ({ id, name, estimatedMinutes })),
            initial.length ? initial.map(({ id, name, estimatedMinutes }) => ({ id, name, estimatedMinutes }))
                .sort((a, b) => a.id.localeCompare(b.id)) :
                [{ id: "general-" + id, name: "Trabajo general", estimatedMinutes: base.totalMinutes }]);
        assert.equal((await request(projectPath + "/" + id, { token: admin.idToken })).totalMinutes, 120);
        await request(projectPath + "/" + id, { method: "PUT", token: admin.idToken,
            body: { ...body.project, name: "Renombrado" } });
        if (initial.length) {
            await request(tasks + "/projects/" + id + "/tasks/" + initial[0].id, {
                method: "DELETE", token: admin.idToken, expect: 204
            });
        }
        assert.equal((await submit(body)).name, "Renombrado");
        assert.equal((await readTasks(id)).length, rows.length);
        if (initial.length) assert.equal((await readTasks(id)).find(row => row.id === initial[0].id).archived, true);
        await submit({ ...body, project: { ...body.project, client: "Cambio de datos" } }, admin.idToken, 409);

        if (initial.length) {
            const collisionId = "initial-" + randomUUID();
            const free = draft("No debe quedar huérfana", 60);
            await submit({ project: { ...base, id: collisionId }, tasks: [free, initial[0]] }, admin.idToken, 409);
            await request(projectPath + "/" + collisionId, { token: admin.idToken, expect: 404 });
            assert.equal((await request(tasks + "/tasks?includeArchived=true", { token: admin.idToken }))
                .some(task => task.id === free.id), false);
        }
    }
    const id = "invalid-initial-" + randomUUID();
    const valid = draft("Válida", 60);
    for (const invalid of [[valid, valid], [valid, draft(" ", 60)], [valid, draft("Sin horas", 0)]]) {
        await submit({ project: { ...base, id }, tasks: invalid }, admin.idToken, 400);
        await request(projectPath + "/" + id, { token: admin.idToken, expect: 404 });
    }
    assert.equal((await request(tasks + "/tasks?includeArchived=true", { token: admin.idToken }))
        .some(task => task.id === valid.id), false);
    console.log("OK: alta atómica con cero, una y varias tareas, cuatro roles, horas independientes, reintentos y colisión sin huérfanos.");
}

async function verifyArchivedProjects(admin, manager, member, supervisor) {
    const catalog = projects + "/projects";
    const people = [admin, manager, member, supervisor];
    const base = { name: "Proyecto de archivo QA", client: "Pruebas", description: "Entorno local",
        totalMinutes: 60, iconIndex: 0, isCompleted: false };
    const date = businessMonday();

    for (const completed of [false, true]) {
        const id = "archive-" + randomUUID();
        const projectPath = catalog + "/" + id;
        const taskPath = tasks + "/projects/" + id + "/tasks";
        const project = { ...base, id };
        await request(catalog, { method: "POST", token: admin.idToken, body: project, expect: 201 });
        for (const user of people.slice(1)) {
            await request(projectPath + "/assignments/" + user.localId, {
                method: "PUT", token: admin.idToken, body: { assigned: true }, expect: 204
            });
            await request(projectPath, { method: "DELETE", token: user.idToken, expect: 403 });
        }
        const task = (await request(taskPath, { token: admin.idToken }))[0];
        const entry = { taskId: task.id, minutes: 60, date, note: "Trabajo conservado" };
        if (completed) {
            await request(projectPath + "/entries/" + randomUUID(), { method: "PUT", token: member.idToken, body: entry });
            await request(projectPath, { method: "PUT", token: manager.idToken, body: { ...project, isCompleted: true } });
        }
        const before = await request(projectPath + "/worklog", { token: supervisor.idToken });
        await request(projectPath, { method: "DELETE", token: admin.idToken, expect: 204 });
        for (const user of people) {
            const token = user.idToken;
            const archived = await request(projectPath, { token });
            assert.equal(archived.archived, true);
            assert.equal(archived.isCompleted, completed);
            assert.equal(archived.registeredMinutes, completed ? 60 : 0);
            assert.equal((await request(catalog + "?includeArchived=true", { token })).filter(row => row.id === id).length, 1);
            assert.ok((await request(catalog, { token })).every(row => row.id !== id));
            assert.deepEqual(await request(taskPath, { token }), [task]);
        }
        const after = await request(projectPath + "/worklog", { token: supervisor.idToken });
        assert.deepEqual(after, { ...before, project: { ...before.project, archived: true } });
        await request(projectPath, { method: "PUT", token: admin.idToken, body: project, expect: 409 });
        await request(projectPath + "/entries/" + randomUUID(), {
            method: "PUT", token: member.idToken, body: entry, expect: 409
        });
        for (const user of [admin, manager]) {
            await request(taskPath + "/" + task.id, { method: "DELETE", token: user.idToken, expect: 409 });
        }
        await request(projectPath + "/assignments/" + member.localId, {
            method: "PUT", token: admin.idToken, body: { assigned: false }, expect: 204
        });
        await request(projectPath + "/worklog", { token: member.idToken, expect: 404 });
        await request(taskPath, { token: member.idToken, expect: 404 });
    }
    console.log("OK: baja lógica con 0 % y después de completar, consulta según los cuatro roles, integridad histórica y bloqueo de escrituras.");
}

if (process.argv.includes("--android-fixtures-only")) {
    await prepareAndroidFixtures(await account("ADMIN"));
    process.exit(0);
}

if (process.argv.includes("--verify-restart")) {
    const saved = JSON.parse(await readFile(output + "/persistence-fixture.json", "utf8"));
    const session = await login(saved.email, saved.password);
    const projectPath = projects + "/projects/" + saved.id;
    const history = await request(projectPath + "/worklog", { token: session.idToken });
    const task = await request(tasks + "/projects/" + saved.id + "/tasks/" + saved.taskId, { token: session.idToken });
    assert.equal(history.project.archived, true);
    assert.equal(history.project.registeredMinutes, 120);
    assert.equal(history.entries.length, 2);
    assert.equal(task.archived, true);
    console.log("OK: proyecto, tarea, dos registros y agregado persistieron tras reiniciar los dos servicios.");
    process.exit(0);
}

const admin = await account("ADMIN");
const manager = await account("PROJECT_MANAGER");
const member = await account("COLLABORATOR");
const supervisor = await account("SUPERVISOR");
const pending = await account();
await verifyInitialTaskCreation(admin, [manager, member, supervisor]);
await verifyArchivedProjects(admin, manager, member, supervisor);
await request(projects + "/projects", { expect: 401 });
await request(tasks + "/tasks", { token: "invalid", expect: 401 });
await request(projects + "/projects", { token: pending.idToken, expect: 403 });
await request(tasks + "/tasks", { token: pending.idToken, expect: 403 });

for (const [person, role] of [[admin, "ADMIN"], [manager, "PROJECT_MANAGER"],
    [member, "COLLABORATOR"], [supervisor, "SUPERVISOR"]]) {
    assert.equal((await request(projects + "/accounts/me", { token: person.idToken })).role, role);
}

const installUrl = projects + "/accounts/me/push-installation";
const subscription = { installationKey: randomBytes(32).toString("hex"),
    token: "fixture:" + randomUUID(), binding: randomBytes(16).toString("hex") };
const bind = (token, body, expect = 204) => request(installUrl, { method: "PUT", token, body, expect });
await bind(undefined, subscription, 401);
await bind(member.idToken, { ...subscription, binding: "wrong" }, 400);
await bind(member.idToken, subscription);
await bind(member.idToken, subscription);
const pushId = value => createHash("sha256").update(value).digest("hex");
const pushPath = firestore + "/push-tokens/" + pushId(subscription.token);
await request(pushPath, { token: member.idToken, expect: 403 });
assert.equal((await request(pushPath, { token: owner })).fields.uid.stringValue, member.localId);
await bind(supervisor.idToken, { ...subscription, installationKey: randomBytes(32).toString("hex") }, 409);
const rotated = { ...subscription, token: "rotated:" + randomUUID(), binding: randomBytes(16).toString("hex") };
await bind(supervisor.idToken, rotated);
await request(pushPath, { token: owner, expect: 404 });
const newPath = firestore + "/push-tokens/" + pushId(rotated.token);
assert.equal((await request(newPath, { token: owner })).fields.uid.stringValue, supervisor.localId);
await request(installUrl + "/remove", { method: "POST", token: member.idToken, body: rotated, expect: 204 });
await request(installUrl + "/remove", { method: "POST", token: supervisor.idToken, body: subscription, expect: 204 });
assert.equal((await request(newPath, { token: owner })).fields.binding.stringValue, rotated.binding);
await request(installUrl + "/remove", { method: "POST", token: supervisor.idToken, body: rotated, expect: 204 });
await request(newPath, { token: owner, expect: 404 });
console.log("OK: instalación FCM autorizada, rotación, aislamiento, revocación y reglas de Firestore.");

const id = "phase1-" + randomUUID();
const project = { id, name: "Proyecto de prueba", client: "Pruebas", description: "Entorno local",
    totalMinutes: 120, iconIndex: 0, isCompleted: false };
const projectUrl = projects + "/projects/" + id;
const tasksUrl = tasks + "/projects/" + id + "/tasks";
const task = { id: "task-" + randomUUID(), projectId: id, name: "Tarea de prueba", description: "", estimatedMinutes: 60 };
await request(projects + "/projects", { method: "POST", token: admin.idToken, body: project, expect: 201 });
const directory = projects + "/accounts";
const memberAssignments = directory + "/" + member.localId + "/assignments";
const memberRole = directory + "/" + member.localId + "/role";
const membership = projectUrl + "/assignments/" + member.localId;
await request(directory, { expect: 401 });
for (const person of [manager, member, supervisor, pending]) {
    await request(directory, { token: person.idToken, expect: 403 });
    await request(memberAssignments, { token: person.idToken, expect: 403 });
    await request(memberRole, { method: "PUT", token: person.idToken, body: { role: "ADMIN" }, expect: 403 });
    for (const assigned of [true, false]) {
        await request(membership, { method: "PUT", token: person.idToken, body: { assigned }, expect: 403 });
    }
}
const page = await request(directory + "?q=" + encodeURIComponent(pending.email.toUpperCase()), { token: admin.idToken });
assert.deepEqual(page.users, [{ uid: pending.localId, name: "", email: pending.email,
    role: "COLLABORATOR", emailVerified: false, disabled: false }]);
await request(projectUrl + "/assignments/missing-user", {
    method: "PUT", token: admin.idToken, body: { assigned: true }, expect: 404
});
assert.deepEqual((await request(memberAssignments, { token: admin.idToken })).projectIds, []);
await request(projectUrl, { token: member.idToken, expect: 404 });
await request(tasksUrl, { token: supervisor.idToken, expect: 404 });
for (const person of [manager, member, supervisor]) {
    await request(projectUrl + "/assignments/" + person.localId, {
        method: "PUT", token: admin.idToken, body: { assigned: true }, expect: 204
    });
    assert.equal((await request(projectUrl, { token: person.idToken })).id, id);
}
const assignedMember = await request(memberAssignments, { token: admin.idToken });
assert.equal(assignedMember.account.role, "COLLABORATOR");
assert.deepEqual(assignedMember.projectIds, [id]);
console.log("OK: directorio Auth, búsqueda y permisos administrativos de los cuatro roles.");
await request(tasksUrl, { method: "POST", token: member.idToken, body: task, expect: 403 });
await request(tasksUrl, { method: "POST", token: manager.idToken, body: task, expect: 201 });
assert.ok((await request(tasksUrl, { token: supervisor.idToken })).some(item => item.id === task.id));
await request(tasksUrl + "/" + task.id, { method: "DELETE", token: supervisor.idToken, expect: 403 });
const date = businessMonday();
const entry1 = "entry-" + randomUUID();
const entry2 = "entry-" + randomUUID();
const input = { taskId: task.id, minutes: 30, date, note: "Registro repetido" };
const log = projectUrl + "/worklog";
await request(firestore + "/projects/" + id, { expect: 403 });
await request(firestore + "/projects/" + id, { token: member.idToken, expect: 403 });
await request(firestore + "/projects/" + id, { method: "PATCH", token: admin.idToken,
    body: { fields: { name: { stringValue: "Denegar escritura" } } }, expect: 403 });
await request(projectUrl, { method: "PUT", token: manager.idToken, body: { ...project, isCompleted: true }, expect: 409 });
const putEntry = (entryId, token, body, expect = 200) =>
    request(projectUrl + "/entries/" + entryId, { method: "PUT", token, body, expect });
await putEntry(entry1, supervisor.idToken, input, 403);
const first = await putEntry(entry1, member.idToken, { ...input, userId: supervisor.localId });
assert.equal(first.userId, member.localId);
assert.deepEqual(await putEntry(entry1, member.idToken, input), first);
await putEntry(entry1, manager.idToken, input, 409);
await putEntry(entry1, member.idToken, { ...input, minutes: 31 }, 409);
await putEntry(entry2, manager.idToken, { ...input, minutes: 90, note: "Segundo propietario" });
const ownerHistory = await request(log, { token: (await login(member.email)).idToken });
assert.equal(ownerHistory.project.registeredMinutes, 120);
assert.deepEqual(ownerHistory.entries.map(row => row.id), [entry1]);
const teamHistory = await request(log, { token: supervisor.idToken });
assert.equal(teamHistory.entries.reduce((sum, row) => sum + row.minutes, 0), 120);
assert.equal(teamHistory.entries.length, 2);
await request(projectUrl, { method: "PUT", token: manager.idToken, body: { ...project, isCompleted: true } });
assert.deepEqual(await putEntry(entry1, member.idToken, input), first);
await putEntry("new-" + randomUUID(), member.idToken, input, 409);
await request(projectUrl + "/assignments/" + member.localId, {
    method: "PUT", token: admin.idToken, body: { assigned: false }, expect: 204
});
assert.deepEqual((await request(memberAssignments, { token: admin.idToken })).projectIds, []);
await request(projectUrl, { token: member.idToken, expect: 404 });
await request(log, { token: member.idToken, expect: 404 });
assert.ok((await request(tasks + "/tasks", { token: member.idToken })).every(row => row.projectId !== id));

await request(projects + "/accounts/" + manager.localId + "/role", {
    method: "PUT", token: admin.idToken, body: { role: "SUPERVISOR" }, expect: 204
});
await request(tasksUrl + "/" + task.id, { token: manager.idToken, expect: 401 });
const changed = await login(manager.email);
await request(tasksUrl + "/" + task.id, { method: "DELETE", token: changed.idToken, expect: 403 });
await adminUpdate(supervisor.localId, { disableUser: true });
await request(projectUrl, { token: supervisor.idToken, expect: 401 });

const resetCode = await code(member.email, "PASSWORD_RESET");
const newPassword = "Phase1-Reset-" + randomUUID() + "-Aa1";
await request(auth + "/accounts:resetPassword" + key, {
    method: "POST", body: { oobCode: resetCode, newPassword }
});
await login(member.email, pass, 400);
await login(member.email, newPassword);
await request(projects + "/accounts/me/profile", {
    method: "PUT", token: admin.idToken, body: { name: "Administrador de prueba" }
});
assert.equal((await request(projects + "/accounts/me", { token: (await login(admin.email)).idToken })).name,
    "Administrador de prueba");
await request(tasksUrl + "/" + task.id, { method: "DELETE", token: admin.idToken, expect: 204 });
await request(projectUrl, { method: "DELETE", token: admin.idToken, expect: 204 });

await mkdir(output, { recursive: true });
await writeFile(output + "/android-test-account.json", JSON.stringify({ email: admin.email, password: pass }));
await writeFile(output + "/persistence-fixture.json", JSON.stringify({ email: admin.email, password: pass, id, taskId: task.id }));
console.log("OK: identidad, cuatro roles, acceso directo a Firestore denegado, CRUD, propiedad, reintentos idempotentes, historial y total compartido.");

if (process.argv.includes("--android-roles")) {
    await prepareAndroidFixtures(admin);
}
