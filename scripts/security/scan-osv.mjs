import { readFile, writeFile } from "node:fs/promises";

const [output, ...inputs] = process.argv.slice(2);
if (!output || inputs.length === 0) throw new Error("Usage: scan-osv.mjs report.json inventory.json ...");
const scopes = {};
const packages = new Map();
for (const input of inputs) {
    const inventory = JSON.parse(await readFile(input, "utf8"));
    for (const [configuration, report] of Object.entries(inventory)) {
        const scope = `${input} ${configuration}`;
        scopes[scope] = { packages: report.packages.length, unresolved: report.unresolved };
        for (const item of report.packages) {
            const id = `${item.name}@${item.version}`;
            if (!packages.has(id)) packages.set(id, { ...item, scopes: [] });
            packages.get(id).scopes.push(scope);
        }
    }
}
const items = [...packages.values()];
if (items.length === 0) throw new Error("No dependencies to scan");
const findings = [];
for (let offset = 0; offset < items.length; offset += 75) {
    let batch = items.slice(offset, offset + 75).map(item => ({ item }));
    while (batch.length) {
        const response = await fetch("https://api.osv.dev/v1/querybatch", {
            method: "POST",
            headers: { "Content-Type": "application/json" },
            signal: AbortSignal.timeout(40_000),
            body: JSON.stringify({ queries: batch.map(({ item, page }) => ({
                version: item.version, package: { name: item.name, ecosystem: "Maven" }, page_token: page
            })) })
        });
        if (!response.ok) throw new Error(`OSV API returned HTTP ${response.status}`);
        const { results } = await response.json();
        if (results?.length !== batch.length) throw new Error("Incomplete OSV response");
        batch = results.flatMap((result, index) => {
            const { item } = batch[index];
            if (result.vulns?.length) findings.push({ ...item, advisories: result.vulns.map(v => v.id) });
            return result.next_page_token ? [{ item, page: result.next_page_token }] : [];
        });
    }
}
const complete = !Object.values(scopes).some(scope => scope.unresolved.length > 0);
await writeFile(output, JSON.stringify({ scannedAt: new Date().toISOString(), complete, packages: items.length, scopes, findings }, null, 2));
console.log(`OSV: ${items.length} dependencias, ${findings.length} resultados, inventario completo: ${complete}`);
if (!complete) process.exitCode = 2;
else if (findings.length) process.exitCode = 1;
