"use strict";

let key = "";
let activeOperation = null;
const field = id => document.getElementById(id);
const show = (id, value) => { field(id).textContent = JSON.stringify(value, null, 2); };
const message = value => { field("message").textContent = value; };

async function api(path, method = "GET", body = null, mutationKey = null) {
  if (!key) throw new Error("Connect with an Admin API key first");
  const headers = { Authorization: `Bearer ${key}`, Accept: "application/json" };
  if (body !== null) headers["Content-Type"] = "application/json";
  if (mutationKey !== null) headers["Idempotency-Key"] = mutationKey;
  const response = await fetch(`/api/v1/${path}`, {
    method, headers, cache: "no-store", credentials: "omit",
    body: body === null ? undefined : JSON.stringify(body)
  });
  const result = await response.json();
  if (!response.ok) throw new Error(`${result.code || response.status}`);
  return result;
}

async function refresh() {
  try {
    const [cluster, nodes, groups, operations] = await Promise.all([
      api("cluster"), api("nodes"), api("groups"), api("operations")
    ]);
    show("cluster", cluster);
    show("nodes", nodes);
    show("groups", groups);
    show("operations", operations);
    field("connection").textContent = "Connected";
  } catch (error) { message(error.message); }
}

async function mutate(path, description) {
  if (!window.confirm(`Confirm ${description}? Review the current cluster state first.`)) return;
  try {
    const operation = await api(path, "POST", null, crypto.randomUUID());
    activeOperation = operation.operationId;
    show("detail", operation);
    message(`Accepted ${activeOperation}`);
    await refresh();
  } catch (error) { message(error.message); }
}

field("connect").addEventListener("click", async () => {
  key = field("credential").value;
  field("credential").value = "";
  await refresh();
});
field("preview").addEventListener("click", async () => {
  try { show("placement", await api("placement/preview")); }
  catch (error) { message(error.message); }
});
field("inspect").addEventListener("click", async () => {
  try { show("detail", await api(`groups/${encodeURIComponent(field("groupId").value)}`)); }
  catch (error) { message(error.message); }
});
field("drain").addEventListener("click", () =>
  mutate(`nodes/${encodeURIComponent(field("nodeId").value)}/drain`, "node drain"));
field("snapshot").addEventListener("click", () =>
  mutate(`groups/${encodeURIComponent(field("groupId").value)}/snapshots`, "snapshot capture"));
field("rebalance").addEventListener("click", () =>
  mutate(`groups/${encodeURIComponent(field("groupId").value)}/rebalance`, "group rebalance"));
setInterval(async () => {
  if (!activeOperation) return;
  try {
    const state = await api(`operations/${activeOperation}`);
    show("detail", state);
    if (["SUCCEEDED", "FAILED", "CANCELLED", "INDETERMINATE"].includes(state.status)) {
      activeOperation = null;
      await refresh();
    }
  } catch (error) { message(error.message); }
}, 1500);
