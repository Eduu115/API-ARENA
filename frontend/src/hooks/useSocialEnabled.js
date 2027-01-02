import { useEffect, useState } from "react";
import { getSocialStatus } from "../lib/socialApi";

// One request per page load, shared by every component that asks.
let statusRequest = null;

function fetchEnabled() {
  if (!statusRequest) {
    statusRequest = getSocialStatus()
      .then((status) => status?.enabled === true)
      .catch(() => {
        statusRequest = null; // ask again next time
        return false;
      });
  }
  return statusRequest;
}

/** Whether the social feed is on (APP_SOCIAL_ENABLED). False until the server says so. */
export function useSocialEnabled(isAuthenticated = true) {
  const [enabled, setEnabled] = useState(false);

  useEffect(() => {
    if (!isAuthenticated) return undefined;
    let cancelled = false;
    fetchEnabled().then((value) => {
      if (!cancelled) setEnabled(value);
    });
    return () => {
      cancelled = true;
    };
  }, [isAuthenticated]);

  return isAuthenticated && enabled;
}
