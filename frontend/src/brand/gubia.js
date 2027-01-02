// Logos copied from the Gubia Digital brand kit (repo gubia-digital, web/public/brand). Do not recolor them.
export const GUBIA_URL = "https://gubiadigital.es";

export const GUBIA_NAME = "Gubia Digital";
/** For light backgrounds. */
export const GUBIA_LOGO = "/brand/gubia/lockup-horizontal-a-color.svg";
/** For dark backgrounds. */
export const GUBIA_LOGO_DARK = "/brand/gubia/lockup-horizontal-a-blanco.svg";

/** Placeholder href until GUBIA_URL is an absolute site. */
export function gubiaHref() {
  const url = typeof GUBIA_URL === "string" ? GUBIA_URL.trim() : "";
  return url || "#";
}

/** Absolute URL for JSON-LD, or null while the official site is unknown. */
export function gubiaUrlOrNull() {
  const url = typeof GUBIA_URL === "string" ? GUBIA_URL.trim() : "";
  return url.startsWith("http://") || url.startsWith("https://") ? url : null;
}
