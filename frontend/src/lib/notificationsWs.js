import { getStoredTokens } from "./authApi.js";
import { getApiBaseUrl } from "./apiBase.js";

// ws(s):// origin for the notifications socket. When the API base is relative
// (same-origin nginx/Vite proxy), derive it from the current page location.
function getWsOrigin() {
  const base = getApiBaseUrl();
  if (base) return base.replace(/^http/, "ws"); // http->ws, https->wss
  const proto = window.location.protocol === "https:" ? "wss:" : "ws:";
  return `${proto}//${window.location.host}`;
}

/**
 * Opens a WebSocket to notification-service. The JWT goes as a second subprotocol
 * (validated at handshake), never in the URL: proxies write URLs to their access logs.
 * @param {{ onEvent?: (msg: { event?: string, notification?: unknown, unreadCount?: number }) => void }} [callbacks]
 * @returns {() => void} disconnect
 */
export function connectNotificationsWs(callbacks = {}) {
  const { onEvent } = callbacks;
  const tokens = getStoredTokens();
  if (!tokens?.accessToken) {
    return () => {};
  }
  let ws;
  try {
    ws = new WebSocket(`${getWsOrigin()}/ws/notifications`, [
      "apiarena.notifications",
      tokens.accessToken,
    ]);
  } catch {
    return () => {};
  }
  ws.onmessage = (ev) => {
    try {
      const data = JSON.parse(ev.data);
      onEvent?.(data);
    } catch {
      /* ignore */
    }
  };
  ws.onerror = () => {};
  return () => {
    try {
      ws.close();
    } catch {
      /* ignore */
    }
  };
}
