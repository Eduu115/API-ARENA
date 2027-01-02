import { createContext, startTransition, useCallback, useContext, useEffect, useLayoutEffect, useMemo } from 'react';
import { Navigate, Outlet, useLocation, useNavigate, useNavigationType, useParams } from 'react-router-dom';
import i18n from '../i18n/index.js';
import { isValidLocale, localePath, parsePathname, resolveEntryLocale } from '../lib/localeRoutes.js';
import { setAppLocale } from '../lib/locale.js';
import LocalePreferenceSync from '../components/LocalePreferenceSync.jsx';
import Footer from '../components/layout/Footer.jsx';
import { useAuth } from '../context/AuthContext.jsx';
import { isAdminEscaping } from '../lib/adminEscape.js';

const LocaleContext = createContext(null);

export function useAppLocale() {
  const ctx = useContext(LocaleContext);
  const { pathname } = useLocation();
  return useMemo(() => {
    if (ctx) return ctx;
    const parsed = parsePathname(pathname);
    return {
      locale: parsed.locale || resolveEntryLocale(),
      path: parsed.path,
    };
  }, [ctx, pathname]);
}

export function useLocalizedPath() {
  const { locale } = useAppLocale();
  return useCallback((path) => localePath(locale, path), [locale]);
}

/** navigate() wrapper that prefixes logical paths with the active locale. */
export function useNavigateLocalized() {
  const navigate = useNavigate();
  const lp = useLocalizedPath();
  return useCallback(
    (to, options) => {
      if (typeof to === 'number') return navigate(to);
      const go = () => {
        if (typeof to === 'string') return navigate(lp(to), options);
        if (to && typeof to === 'object' && to.pathname) {
          return navigate({ ...to, pathname: lp(to.pathname) }, options);
        }
        return navigate(to, options);
      };
      startTransition(go);
    },
    [navigate, lp],
  );
}

export function RootLocaleRedirect() {
  const location = useLocation();
  const target = localePath(resolveEntryLocale(), location.pathname === '/' ? '/' : location.pathname);
  const suffix = `${location.search || ''}${location.hash || ''}`;
  return <Navigate to={`${target}${suffix}`} replace />;
}

export default function LocaleLayout() {
  const { locale: localeParam } = useParams();
  const location = useLocation();
  const { isAuthenticated, isLoading, user } = useAuth();
  const locale = isValidLocale(localeParam) ? localeParam : null;
  const { path } = parsePathname(location.pathname);

  useEffect(() => {
    if (!locale) return;
    const next = locale === 'es' ? 'es' : 'en';
    setAppLocale(next);
    if (i18n.language !== next) {
      i18n.changeLanguage(next);
    }
  }, [locale]);

  // A new page starts at the top. Back and forward keep the position the browser restores.
  const navigationType = useNavigationType();
  useLayoutEffect(() => {
    if (navigationType !== 'POP' && !window.location.hash) window.scrollTo(0, 0);
    // eslint-disable-next-line react-hooks/exhaustive-deps -- only when the page changes
  }, [path]);

  const value = useMemo(
    () => ({ locale: locale || resolveEntryLocale(), path }),
    [locale, path],
  );

  // Bunker isolation: an authenticated admin is bounced back to /admin from the normal site,
  // unless they explicitly used the "Go to site" escape hatch (per-tab flag).
  const bounceToAdmin =
    !isLoading &&
    isAuthenticated &&
    String(user?.role || '').toUpperCase() === 'ADMIN' &&
    !isAdminEscaping();

  if (!locale) {
    const logical = location.pathname.startsWith('/') ? location.pathname : `/${location.pathname}`;
    const target = localePath(resolveEntryLocale(), logical);
    const suffix = `${location.search || ''}${location.hash || ''}`;
    return <Navigate to={`${target}${suffix}`} replace />;
  }

  return (
    <LocaleContext.Provider value={value}>
      <LocalePreferenceSync />
      {bounceToAdmin ? <Navigate to="/admin" replace /> : (
        <>
          <Outlet />
          {path !== '/' && <Footer />}
        </>
      )}
    </LocaleContext.Provider>
  );
}
