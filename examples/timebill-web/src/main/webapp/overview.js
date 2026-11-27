// SPDX-License-Identifier: MIT
async function loadOverview() {
    const response = await fetch("api/overview", {cache: "no-store"});
    if (!response.ok) throw new Error("Could not load store statistics (HTTP " + response.status + ").");
    const stats = await response.json();
    const format = new Intl.NumberFormat();
    for (const field of document.querySelectorAll(".counts dd")) {
        field.textContent = format.format(stats[field.id]);
    }
    document.getElementById("indexCount").textContent = format.format(stats.indexes.length);
    const indexes = document.getElementById("indexes");
    for (const index of stats.indexes) {
        const row = indexes.insertRow();
        const button = document.createElement("button");
        button.type = "button";
        button.textContent = index.name;
        button.onclick = () => browseIndex(index.name);
        row.insertCell().append(button);
        row.insertCell().textContent = format.format(index.keys);
    }
    document.getElementById("statistics").hidden = false;
    document.getElementById("status").textContent = "";
}
loadOverview().catch(error => { document.getElementById("status").textContent = error.message; });

const keys = document.getElementById("keys");
const matches = document.getElementById("matches");
const keyStatus = document.getElementById("key-status");
let pendingBrowse;

function startRequest() {
    pendingBrowse?.abort();
    pendingBrowse = new AbortController();
    matches.replaceChildren();
    return pendingBrowse.signal;
}

async function readIndex(path, params, signal) {
    const response = await fetch("api/" + path + "?" + new URLSearchParams(params), {signal, cache: "no-store"});
    if (!response.ok) throw new Error("Index request failed (HTTP " + response.status + ").");
    return response.json();
}

function keyLabel(hex) {
    if (!hex.length) return "(empty key)";
    const bytes = Uint8Array.from(hex.match(/../g), pair => parseInt(pair, 16));
    try {
        const text = new TextDecoder("utf-8", {fatal: true, ignoreBOM: true}).decode(bytes);
        if (!/[\p{C}]/u.test(text)) return JSON.stringify(text) + " · 0x" + hex;
    } catch (error) { if (!(error instanceof TypeError)) throw error; }
    return "0x" + hex;
}

async function browseIndex(index) {
    const signal = startRequest();
    document.getElementById("key-browser").hidden = false;
    document.getElementById("key-heading").textContent = index;
    keys.replaceChildren();
    keys.disabled = true;
    keyStatus.textContent = "Loading keys…";
    try {
        const rows = await readIndex("index-keys", {index}, signal);
        if (signal.aborted) return;
        for (const hex of rows) keys.add(new Option(keyLabel(hex), hex));
        keys.disabled = !rows.length;
        keys.onchange = () => showMatches(index, keys.value);
        if (rows.length) await showMatches(index, keys.value);
        else keyStatus.textContent = "This index has no keys.";
    } catch (error) { if (!signal.aborted) keyStatus.textContent = error.message; }
}

async function showMatches(index, key) {
    const signal = startRequest();
    keyStatus.textContent = "Loading indexed revisions…";
    try {
        const rows = await readIndex("index-revisions", {index, key}, signal);
        if (signal.aborted) return;
        keyStatus.textContent = rows.length ? "Select a revision to open its diagram." : "No revisions for this key.";
        for (const row of rows) {
            const link = document.createElement("a");
            link.href = "api/objects/" + row.history + "/" + row.revision;
            link.textContent = row.history + " · " + row.revision;
            const item = document.createElement("li");
            item.append(link);
            matches.append(item);
        }
    } catch (error) { if (!signal.aborted) keyStatus.textContent = error.message; }
}
