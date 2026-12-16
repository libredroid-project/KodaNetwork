// SPDX-License-Identifier: GPL-3.0-only
import test from "node:test";
import assert from "node:assert/strict";
import { serverStatus } from "../functions/_shared/serverStatus.ts";

test("stale server counts disappear from the API until a new report arrives", () => {
  const now = Date.parse("2026-12-15T10:00:00Z");
  const row = { server_version: "1.12.2 | Alex", online_players: 1, last_online: new Date(now - 60000).toISOString() };
  assert.deepEqual(serverStatus(row, now), { status: "OFFLINE", version: "", players: 0 });
  assert.deepEqual(serverStatus(row, now - 1), { status: "ONLINE", version: "1.12.2", players: 1 });
  for (const server_version of ["CMD:START", "OFFLINE|1.12.2", "DELETED", "HIBERNATED", ""]) {
    assert.equal(serverStatus({ ...row, server_version }, now - 1).players, 0);
  }
  assert.equal(serverStatus({ ...row, last_online: null }, now).status, "OFFLINE");
  assert.equal(serverStatus({ ...row, last_online: "invalid" }, now).status, "OFFLINE");
});
