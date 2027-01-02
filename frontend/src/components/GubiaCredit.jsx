import { GUBIA_LOGO, GUBIA_LOGO_DARK, GUBIA_NAME, gubiaHref } from "../brand/gubia";
import "./gubia-credit.css";

/** Linked logo. CSS shows the version that matches the theme. The kit asks for at least 120px of width. */
export function GubiaLogo() {
  return (
    <a className="gubia-logo" href={gubiaHref()} target="_blank" rel="noopener noreferrer" aria-label={GUBIA_NAME}>
      <img className="gubia-logo-dark" src={GUBIA_LOGO_DARK} alt="" width="124" height="48" />
      <img className="gubia-logo-light" src={GUBIA_LOGO} alt="" width="124" height="48" />
    </a>
  );
}

export default function GubiaCredit() {
  return (
    <p className="gubia-credit">
      <span>Developed by</span>
      <GubiaLogo />
    </p>
  );
}
