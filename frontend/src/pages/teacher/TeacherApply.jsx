import { useCallback, useEffect, useState } from "react";
import { useNavigate } from "react-router-dom";
import { useTranslation } from "react-i18next";
import LocaleLink from "../../components/LocaleLink";
import Topbar from "../../components/Topbar";
import BottomNav from "../../components/BottomNav";
import CustomCursor from "../../components/CustomCursor";
import { useAuth } from "../../context/AuthContext";
import * as authApi from "../../lib/authApi";
import { usePageMeta } from "../../lib/usePageMeta";
import { useAppLocale, useLocalizedPath } from "../../routes/LocaleLayout";
import "../challenges/challenges.css";
import "../docs/docsHub.css";
import "../auth/auth-pages.css";

const EMPTY_FORM = {
  institutionName: "",
  institutionalEmail: "",
  personalEmail: "",
  subject: "",
  message: "",
};

function sameEmail(a, b) {
  return a.trim().toLowerCase() === b.trim().toLowerCase();
}

/**
 * /:locale/teacher/apply — the request the /teachers guide promises.
 * States: prerequisites missing, form, code step, pending, approved, rejected.
 */
export default function TeacherApply() {
  const { locale } = useAppLocale();
  const { t } = useTranslation("teacher");
  const tr = useCallback((key, options) => t(`apply.${key}`, { ...options, lng: locale }), [t, locale]);
  const { user, loadUser } = useAuth();
  const navigate = useNavigate();
  const lp = useLocalizedPath();

  const [status, setStatus] = useState(null);
  const [loadError, setLoadError] = useState(false);
  const [step, setStep] = useState("form"); // form | code
  const [reapplying, setReapplying] = useState(false);
  const [form, setForm] = useState(EMPTY_FORM);
  const [code, setCode] = useState("");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState(null);
  const [notice, setNotice] = useState(null);

  usePageMeta({ title: tr("metaTitle"), description: tr("metaDescription"), path: "/teacher/apply" });

  useEffect(() => {
    let cancelled = false;
    authApi
      .getMyTeacherApplication()
      .then((s) => !cancelled && setStatus(s))
      .catch(() => !cancelled && setLoadError(true));
    return () => {
      cancelled = true;
    };
  }, []);

  // The role changed server-side on approval; refresh the session user so the teacher area opens.
  const approved = status?.application?.status === "APPROVED" && status?.role === "TEACHER";
  useEffect(() => {
    if (approved && user && user.role !== "TEACHER") loadUser();
  }, [approved, user, loadUser]);

  function explain(e) {
    const key = e?.code;
    return key && t(`apply.errors.${key}`, { lng: locale, defaultValue: "" })
      ? tr(`errors.${key}`)
      : e?.message || tr("errors.generic");
  }

  function setField(name) {
    return (e) => setForm((f) => ({ ...f, [name]: e.target.value }));
  }

  async function sendCode(e) {
    e?.preventDefault();
    setError(null);
    setNotice(null);
    if (sameEmail(form.institutionalEmail, form.personalEmail)) {
      setError(tr("form.sameEmails"));
      return;
    }
    setBusy(true);
    try {
      await authApi.sendTeacherApplicationCode(form.institutionalEmail.trim());
      if (step === "code") setNotice(tr("code.resent"));
      setStep("code");
      setCode("");
    } catch (e2) {
      setError(explain(e2));
    } finally {
      setBusy(false);
    }
  }

  async function submit(e) {
    e.preventDefault();
    setError(null);
    setNotice(null);
    setBusy(true);
    try {
      const application = await authApi.submitTeacherApplication({
        institutionName: form.institutionName.trim(),
        institutionalEmail: form.institutionalEmail.trim(),
        personalEmail: form.personalEmail.trim(),
        subject: form.subject.trim() || null,
        message: form.message.trim() || null,
        code: code.trim(),
      });
      setStatus((s) => ({ ...s, eligible: false, application }));
      setReapplying(false);
      setStep("form");
      setForm(EMPTY_FORM);
      setCode("");
    } catch (e2) {
      setError(explain(e2));
    } finally {
      setBusy(false);
    }
  }

  const application = status?.application ?? null;
  const appStatus = application?.status ?? null;

  function renderSubmitted() {
    const rows = [
      ["institution", application.institutionName],
      ["institutionalEmail", application.institutionalEmail],
      ["personalEmail", application.personalEmail],
      ["subject", application.subject],
      ["message", application.message],
    ].filter(([, v]) => v);
    return (
      <dl>
        {rows.map(([key, value]) => (
          <div key={key} style={{ marginTop: 16 }}>
            <dt className="auth-label">{tr(`fields.${key}`)}</dt>
            <dd className="docs-paragraph" style={{ margin: "6px 0 0", whiteSpace: "pre-wrap" }}>
              {value}
            </dd>
          </div>
        ))}
        {application.createdAt && (
          <div style={{ marginTop: 16 }}>
            <dt className="auth-label">{tr("pending.submittedAt")}</dt>
            <dd className="docs-paragraph" style={{ margin: "6px 0 0" }}>
              {new Date(application.createdAt).toLocaleString(locale)}
            </dd>
          </div>
        )}
      </dl>
    );
  }

  function renderMissing() {
    return (
      <section className="docs-section">
        <h3 className="docs-section-title">{tr("missing.heading")}</h3>
        <p className="docs-paragraph">{tr("missing.lead")}</p>
        <ul className="docs-points">
          <li>
            {tr("missing.email")}{" "}
            {status.emailVerified ? (
              <span>({tr("missing.done")})</span>
            ) : (
              <LocaleLink to="/verify-email" state={{ email: user?.email ?? "" }}>
                {tr("missing.emailLink")} →
              </LocaleLink>
            )}
          </li>
          <li>
            {tr("missing.twoFactor")}{" "}
            {status.twoFactorEnabled ? (
              <span>({tr("missing.done")})</span>
            ) : (
              <LocaleLink to="/perfil#security-heading">{tr("missing.twoFactorLink")} →</LocaleLink>
            )}
          </li>
        </ul>
      </section>
    );
  }

  function renderForm() {
    if (step === "code") {
      return (
        <section className="docs-section">
          <h3 className="docs-section-title">{tr("code.heading")}</h3>
          <p className="docs-paragraph">{tr("code.lead", { email: form.institutionalEmail.trim() })}</p>
          <form onSubmit={submit}>
            <div className="auth-fields">
              <div>
                <label htmlFor="teacher-apply-code" className="auth-label">
                  {tr("code.label")}
                </label>
                <input
                  id="teacher-apply-code"
                  className="auth-input"
                  inputMode="numeric"
                  autoComplete="one-time-code"
                  placeholder="123456"
                  maxLength={6}
                  value={code}
                  onChange={(e) => setCode(e.target.value.replace(/\D/g, ""))}
                  autoFocus
                  required
                />
              </div>
            </div>
            <button type="submit" className="auth-submit" disabled={busy || code.length !== 6}>
              {busy ? tr("code.submitting") : tr("code.submit")}
            </button>
          </form>
          <div className="auth-actions">
            <button type="button" className="auth-btn-outline" disabled={busy} onClick={sendCode}>
              {tr("code.resend")}
            </button>
            <button
              type="button"
              className="auth-btn-outline"
              disabled={busy}
              onClick={() => {
                setStep("form");
                setError(null);
                setNotice(null);
              }}
            >
              {tr("code.back")}
            </button>
          </div>
        </section>
      );
    }
    return (
      <section className="docs-section">
        <h3 className="docs-section-title">{tr("form.heading")}</h3>
        <p className="docs-paragraph">{tr("form.lead")}</p>
        <form onSubmit={sendCode}>
          <div className="auth-fields">
            <div>
              <label htmlFor="teacher-apply-institution" className="auth-label">
                {tr("form.institution")}
              </label>
              <input
                id="teacher-apply-institution"
                className="auth-input"
                maxLength={150}
                value={form.institutionName}
                onChange={setField("institutionName")}
                required
              />
            </div>
            <div className="auth-field-grid">
              <div>
                <label htmlFor="teacher-apply-inst-email" className="auth-label">
                  {tr("form.institutionalEmail")}
                </label>
                <input
                  id="teacher-apply-inst-email"
                  className="auth-input"
                  type="email"
                  autoComplete="off"
                  maxLength={100}
                  value={form.institutionalEmail}
                  onChange={setField("institutionalEmail")}
                  required
                />
                <p className="auth-help-text">{tr("form.institutionalEmailHelp")}</p>
              </div>
              <div>
                <label htmlFor="teacher-apply-personal-email" className="auth-label">
                  {tr("form.personalEmail")}
                </label>
                <input
                  id="teacher-apply-personal-email"
                  className="auth-input"
                  type="email"
                  autoComplete="email"
                  maxLength={100}
                  value={form.personalEmail}
                  onChange={setField("personalEmail")}
                  required
                />
                <p className="auth-help-text">{tr("form.personalEmailHelp")}</p>
              </div>
            </div>
            <div>
              <label htmlFor="teacher-apply-subject" className="auth-label">
                {tr("form.subject")} <span className="auth-help-text">({tr("form.optional")})</span>
              </label>
              <input
                id="teacher-apply-subject"
                className="auth-input"
                maxLength={150}
                value={form.subject}
                onChange={setField("subject")}
              />
            </div>
            <div>
              <label htmlFor="teacher-apply-message" className="auth-label">
                {tr("form.message")} <span className="auth-help-text">({tr("form.optional")})</span>
              </label>
              <textarea
                id="teacher-apply-message"
                className="auth-input"
                rows={4}
                maxLength={1000}
                value={form.message}
                onChange={setField("message")}
                style={{ resize: "vertical" }}
              />
            </div>
          </div>
          <button type="submit" className="auth-submit" disabled={busy}>
            {busy ? tr("form.sending") : tr("form.sendCode")}
          </button>
        </form>
      </section>
    );
  }

  function renderBody() {
    if (loadError) return <div className="auth-alert" role="alert">{tr("loadError")}</div>;
    if (!status) return <p className="docs-paragraph">{tr("loading")}</p>;

    if (appStatus === "PENDING") {
      return (
        <section className="docs-section">
          <h3 className="docs-section-title">{tr("pending.heading")}</h3>
          <p className="docs-paragraph">{tr("pending.lead")}</p>
          {renderSubmitted()}
        </section>
      );
    }
    if (status.role === "TEACHER") {
      return (
        <section className="docs-section">
          <h3 className="docs-section-title">
            {appStatus === "APPROVED" ? tr("approved.heading") : tr("role.teacher")}
          </h3>
          {appStatus === "APPROVED" && <p className="docs-paragraph">{tr("approved.lead")}</p>}
          <footer className="docs-doc-footer">
            <div className="docs-next-row">
              <LocaleLink to="/teacher" className="docs-next-btn">
                {tr("role.teacherLink")}
                <span className="docs-next-btn-arrow" aria-hidden="true">
                  →
                </span>
              </LocaleLink>
            </div>
          </footer>
        </section>
      );
    }
    if (status.role !== "STUDENT") {
      return <p className="docs-paragraph">{tr("role.admin")}</p>;
    }
    if (appStatus === "REJECTED" && !reapplying) {
      return (
        <section className="docs-section">
          <h3 className="docs-section-title">{tr("rejected.heading")}</h3>
          <p className="docs-paragraph">{tr("rejected.lead")}</p>
          <dl>
            <dt className="auth-label">{tr("rejected.reason")}</dt>
            <dd className="docs-paragraph" style={{ margin: "6px 0 0", whiteSpace: "pre-wrap" }}>
              {application.rejectionReason}
            </dd>
          </dl>
          <div className="auth-actions">
            <button
              type="button"
              className="auth-btn-outline"
              onClick={() => {
                setReapplying(true);
                setForm({
                  ...EMPTY_FORM,
                  institutionName: application.institutionName || "",
                  institutionalEmail: application.institutionalEmail || "",
                  personalEmail: application.personalEmail || "",
                  subject: application.subject || "",
                });
              }}
            >
              {tr("rejected.applyAgain")}
            </button>
          </div>
        </section>
      );
    }
    if (!status.emailVerified || !status.twoFactorEnabled) return renderMissing();
    return renderForm();
  }

  return (
    <div className="challenges-page">
      <CustomCursor />
      <div className="ch-grid-bg" />
      <div className="ch-layout" style={{ gridTemplateColumns: "1fr" }}>
        <Topbar onMenuToggle={() => {}} sidebarOpen={false} showSidebarToggle={false} />
        <main className="ch-main">
          <div className="docs-hub-wrap">
            <div className="docs-hub-header">
              <div>
                <div className="ch-page-eyebrow">{tr("eyebrow")}</div>
                <h1 className="ch-page-title">
                  {tr("titleBefore")} <em>{tr("titleEm")}</em>
                </h1>
              </div>
              <div className="docs-hub-header-actions">
                <button type="button" className="docs-back-btn" onClick={() => navigate(lp("/teachers"))}>
                  {tr("backToGuide")}
                </button>
              </div>
            </div>

            <nav className="docs-breadcrumb" aria-label={tr("breadcrumb")}>
              <LocaleLink to="/">{tr("home")}</LocaleLink>
              <span>/</span>
              <LocaleLink to="/teachers">{tr("guide")}</LocaleLink>
              <span>/</span>
              <span aria-current="page">{tr("metaTitle")}</span>
            </nav>

            <div className="docs-content">
              <article className="docs-article">
                <header className="docs-article-head">
                  <h2 className="docs-article-title">{tr("metaTitle")}</h2>
                  <p className="docs-article-summary">{tr("summary")}</p>
                </header>
                {error && (
                  <div className="auth-alert" role="alert">
                    {error}
                  </div>
                )}
                {notice && (
                  <div className="auth-alert auth-alert--ok" role="status">
                    {notice}
                  </div>
                )}
                {renderBody()}
              </article>
            </div>
          </div>
        </main>
      </div>
      <BottomNav />
    </div>
  );
}
