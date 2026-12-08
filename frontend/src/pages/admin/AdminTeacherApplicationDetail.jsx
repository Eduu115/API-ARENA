import { useEffect, useState } from "react";
import { Link, useParams } from "react-router-dom";
import {
  approveTeacherApplication,
  getTeacherApplication,
  rejectTeacherApplication,
} from "../../lib/adminApi";
import { useAdminCaps } from "./useAdminCaps";
import { fmtDate, teacherAppPill } from "./adminFormat";

const REASON_MAX = 500;

function Row({ label, wide, children }) {
  return (
    <div className={`admin-spec__row${wide ? " admin-spec__row--wide" : ""}`}>
      <dt>{label}</dt>
      <dd>{children || "—"}</dd>
    </div>
  );
}

export default function AdminTeacherApplicationDetail() {
  const { id } = useParams();
  const { canModerate } = useAdminCaps();
  const [app, setApp] = useState(null);
  const [error, setError] = useState(null);
  const [busy, setBusy] = useState(false);
  const [toast, setToast] = useState(null);
  const [rejecting, setRejecting] = useState(false);
  const [reason, setReason] = useState("");

  useEffect(() => {
    let cancelled = false;
    getTeacherApplication(id)
      .then((a) => !cancelled && setApp(a))
      .catch((e) => !cancelled && setError(e?.message ?? "Failed to load request"));
    return () => {
      cancelled = true;
    };
  }, [id]);

  function flash(msg) {
    setToast(msg);
    setTimeout(() => setToast(null), 3500);
  }

  async function approve() {
    if (!window.confirm(`Approve ${app.username}? Their role becomes TEACHER and they get an email.`)) return;
    setBusy(true);
    try {
      setApp(await approveTeacherApplication(id));
      flash("Approved ✓");
    } catch (e) {
      window.alert(e?.message ?? "Approve failed");
    } finally {
      setBusy(false);
    }
  }

  async function confirmReject() {
    if (!reason.trim()) return;
    setBusy(true);
    try {
      setApp(await rejectTeacherApplication(id, reason.trim()));
      setRejecting(false);
      setReason("");
      flash("Rejected ✓");
    } catch (e) {
      window.alert(e?.message ?? "Reject failed");
    } finally {
      setBusy(false);
    }
  }

  if (error) return <div className="admin-alert">{error}</div>;
  if (!app) return <div className="admin-muted">Loading…</div>;

  const pending = app.status === "PENDING";

  return (
    <div>
      <Link to="/admin/teacher-applications" className="admin-link admin-mono">
        ← Teacher requests
      </Link>
      <div className="admin-eyebrow" style={{ marginTop: 12 }}>
        Request #{app.id} · <span className={`admin-pill ${teacherAppPill(app.status)}`}>{app.status}</span>
      </div>
      <h1 className="admin-h1">{app.username ?? `User #${app.userId}`}</h1>

      {toast && (
        <div className="admin-toast" role="status" aria-live="polite">
          {toast}
        </div>
      )}

      {pending && !canModerate && (
        <div className="admin-muted" style={{ marginBottom: 10 }}>
          You don't hold the Moderation capability — approve and reject are hidden.
        </div>
      )}

      {pending && canModerate && (
        <div className="admin-toolbar" role="group" aria-label="Request actions">
          <div className="admin-toolbar__group">
            <button className="admin-btn admin-btn--primary admin-btn--sm" disabled={busy} onClick={approve}>
              Approve
            </button>
            <button
              className="admin-btn admin-btn--danger admin-btn--sm"
              disabled={busy}
              onClick={() => setRejecting(true)}
            >
              Reject…
            </button>
          </div>
        </div>
      )}

      <div className="admin-hero" style={{ marginTop: 18 }}>
        <section className="admin-spec">
          <div className="admin-spec__head">Request</div>
          <dl className="admin-spec__grid">
            <Row label="Institution" wide>
              {app.institutionName}
            </Row>
            <Row label="Institutional email" wide>
              <span className="admin-mono">{app.institutionalEmail}</span>{" "}
              <span className="admin-pill admin-pill--ok" title={fmtDate(app.institutionalEmailVerifiedAt)}>
                code verified
              </span>
            </Row>
            <Row label="Personal email" wide>
              <span className="admin-mono">{app.personalEmail}</span>
            </Row>
            <Row label="What they teach" wide>
              {app.subject}
            </Row>
            <Row label="Message" wide>
              {app.message && <span style={{ whiteSpace: "pre-wrap" }}>{app.message}</span>}
            </Row>
            <Row label="Sent">{fmtDate(app.createdAt)}</Row>
          </dl>
        </section>

        <section className="admin-spec">
          <div className="admin-spec__head">Account & review</div>
          <dl className="admin-spec__grid">
            <Row label="User" wide>
              <Link to={`/admin/users/${app.userId}`} className="admin-link">
                {app.username ?? `#${app.userId}`}
              </Link>
            </Row>
            <Row label="Account email" wide>
              <span className="admin-mono">{app.accountEmail}</span>
            </Row>
            <Row label="Current role">
              {app.accountRole && (
                <span className={`admin-role admin-role--${app.accountRole.toLowerCase()}`}>{app.accountRole}</span>
              )}
            </Row>
            <Row label="Reviewed">{app.reviewedAt ? fmtDate(app.reviewedAt) : null}</Row>
            <Row label="Reviewed by">{app.reviewedByUsername}</Row>
            {app.status === "REJECTED" && (
              <Row label="Rejection reason" wide>
                <span style={{ whiteSpace: "pre-wrap" }}>{app.rejectionReason}</span>
              </Row>
            )}
          </dl>
        </section>
      </div>

      {rejecting && (
        <div className="admin-modal__backdrop" onClick={() => !busy && setRejecting(false)}>
          <div
            className="admin-modal admin-modal--wide"
            onClick={(e) => e.stopPropagation()}
            role="dialog"
            aria-modal="true"
            aria-label={`Reject request from ${app.username}`}
          >
            <div className="admin-modal__title">Reject request from {app.username}</div>
            <div className="admin-modal__hint">
              The reason is emailed to the applicant and shown on their request page. They can apply again.
            </div>
            <div className="admin-formfield">
              <span className="admin-formfield__label">
                Reason <span aria-hidden="true">*</span>
                <span className="admin-formfield__count">
                  {reason.length}/{REASON_MAX}
                </span>
              </span>
              <textarea
                className="admin-input admin-textarea"
                placeholder="What is missing or why it was not approved…"
                maxLength={REASON_MAX}
                value={reason}
                onChange={(e) => setReason(e.target.value)}
                autoFocus
                required
              />
            </div>
            <div className="admin-modal__actions">
              <button
                type="button"
                className="admin-btn admin-btn--ghost"
                disabled={busy}
                onClick={() => setRejecting(false)}
              >
                Cancel
              </button>
              <button
                type="button"
                className="admin-btn admin-btn--danger"
                disabled={busy || !reason.trim()}
                onClick={confirmReject}
              >
                Confirm reject
              </button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
