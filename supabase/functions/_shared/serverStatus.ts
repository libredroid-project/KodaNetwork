// SPDX-License-Identifier: GPL-3.0-only
// Keep in sync with koda-expire-server-heartbeats. A phone can run multiple
// servers, so app_last_ping is not evidence that a specific world is alive.
export function serverStatus(row: {server_version?: string | null; last_online?: string | null; online_players?: number | null}, now = Date.now()) {
  const raw = String(row.server_version ?? "").trim();
  const seen = Date.parse(row.last_online ?? "");
  const online = !!raw && raw !== "HIBERNATED" && raw !== "DELETED"
    && !raw.startsWith("OFFLINE") && !raw.startsWith("CMD:")
    && Number.isFinite(seen) && now - seen < 60_000;
  return {
    status: online ? "ONLINE" : raw === "HIBERNATED" ? "HIBERNATED" : "OFFLINE",
    version: online ? raw.split(" | ")[0].trim() : "",
    players: online ? Number(row.online_players) || 0 : 0,
  };
}
