// SPDX-License-Identifier: MIT
const el = id => document.getElementById(id);
let layouts = [];
const pendingDiagrams = new Map();
async function request(path, options) {
    const response = await fetch("api/" + path, options);
    if (!response.ok) throw new Error("Request failed (" + response.status + ")");
    return response;
}
function report(error) { el("status").textContent = error.message; }
async function renderDiagram(target, path) {
    pendingDiagrams.get(target)?.abort();
    el(target).replaceChildren();
    if (!path) return;
    const controller = new AbortController();
    pendingDiagrams.set(target, controller);
    try {
        const response = await request(path, {signal: controller.signal});
        const svg = new DOMParser().parseFromString(await response.text(), "image/svg+xml").documentElement;
        if (svg.localName !== "svg") throw new Error("Invalid revision diagram");
        if (!controller.signal.aborted) el(target).replaceChildren(document.importNode(svg, true));
    } catch (error) { if (!controller.signal.aborted) report(error); }
}
function showDiagram() {
    const layout = layouts[el("layouts").value];
    el("details").textContent = layout ? "History " + layout.history + " · Revision " + layout.revision : "No matching revisions.";
    return renderDiagram("diagram", layout && "layouts/" + layout.history + "/" + layout.revision);
}
function showObject() {
    const id = el("objects").value;
    return renderDiagram("object-diagram", id && "objects/" + id + "?includeHeader=" + el("include-header").checked);
}
async function loadObjects() {
    const rows = await (await request("objects")).json();
    const select = el("objects");
    const previous = select.value;
    const options = rows.map(row => new Option(row.name.split(".").pop() + " · " + row.history + " · " + row.revision,
        row.history + "/" + row.revision));
    select.replaceChildren(...(options.length ? options : [new Option("No stored objects", "")]));
    if (options.some(option => option.value === previous)) select.value = previous;
    select.disabled = el("include-header").disabled = !options.length;
    await showObject();
}
function filterLayouts() {
    const select = el("layouts");
    const previous = select.value;
    const options = layouts.flatMap((layout, i) => layout.name.toLowerCase().includes(el("filter").value.toLowerCase())
        ? [new Option(layout.name + " · " + layout.revision, String(i))] : []);
    select.replaceChildren(...options);
    const preferred = options.find(o => o.value === previous) ?? options.find(o => layouts[o.value].name.endsWith(".Timesheet"));
    if (preferred) select.value = preferred.value;
    showDiagram();
}
async function loadWorkspaces() {
    const rows = await (await request("workspaces")).json();
    el("workspaces").replaceChildren(...rows.map(row => {
        const li = document.createElement("li");
        li.textContent = row.name + " · " + row.tasks + " tasks";
        return li;
    }));
}
el("filter").oninput = filterLayouts;
el("layouts").onchange = showDiagram;
el("objects").onchange = el("include-header").onchange = showObject;
el("create").onclick = async () => {
    el("create").disabled = true;
    try { await request("workspaces", {method: "POST"}); await Promise.all([loadWorkspaces(), loadObjects()]); }
    catch (error) { report(error); }
    finally { el("create").disabled = false; }
};
request("layouts").then(r => r.json()).then(rows => { layouts = rows; filterLayouts(); }).catch(report);
loadWorkspaces().catch(report);
loadObjects().catch(report);
