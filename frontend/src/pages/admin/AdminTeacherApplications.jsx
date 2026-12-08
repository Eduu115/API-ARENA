import { useEffect, useState } from "react";
import { Link } from "react-router-dom";
import { listTeacherApplications } from "../../lib/adminApi";
import { fmtDate, teacherAppPill } from "./adminFormat";

const STATUSES = ["PENDING", "APPROVED", "REJECTED"];

/** Teacher request queue. Pending reads oldest first; the backend sorts. */
export default function AdminTeacherApplications() {
  const [status, setStatus] = useState("PENDING");
  const [page, setPage] = useState(0);
  const [data, setData] = useState(null);
  const [error, setError] = useState(null);

  useEffect(() => {
    let cancelled = false;
    listTeacherApplications({ status, page, size: 25 })
      .then((d) => {
        if (cancelled) return;
        setError(null);
        setData(d);
      })
      .catch((e) => !cancelled && setError(e?.message ?? "Failed to load requests"));
    return () => {
      cancelled = true;
    };
  }, [status, page]);

  const rows = data?.content ?? [];

  return (
    <div>
      <div className="admin-eyebrow">Review queue</div>
      <h1 className="admin-h1">Teacher requests</h1>

      <div className="admin-filters">
        <select
          className="admin-input"
          value={status}
          onChange={(e) => {
            setPage(0);
            setStatus(e.target.value);
          }}
        >
          {STATUSES.map((s) => (
            <option key={s} value={s}>
              {s}
            </option>
          ))}
          <option value="">Any status</option>
        </select>
      </div>

      {error && <div className="admin-alert">{error}</div>}

      <div className="admin-table-wrap">
        <table className="admin-table">
          <thead>
            <tr>
              <th>Sent</th>
              <th>User</th>
              <th>Institution</th>
              <th>Institutional email</th>
              <th>Status</th>
              <th>Reviewed</th>
            </tr>
          </thead>
          <tbody>
            {rows.map((a) => (
              <tr key={a.id}>
                <td className="admin-muted">{fmtDate(a.createdAt)}</td>
                <td>
                  <Link to={`/admin/teacher-applications/${a.id}`} className="admin-link">
                    {a.username ?? `#${a.userId}`}
                  </Link>
                  <div className="admin-muted">{a.accountEmail}</div>
                </td>
                <td>{a.institutionName}</td>
                <td className="admin-mono">{a.institutionalEmail}</td>
                <td>
                  <span className={`admin-pill ${teacherAppPill(a.status)}`}>{a.status}</span>
                </td>
                <td className="admin-muted">
                  {a.reviewedAt ? `${fmtDate(a.reviewedAt)} · ${a.reviewedByUsername ?? "—"}` : "—"}
                </td>
              </tr>
            ))}
            {rows.length === 0 && (
              <tr>
                <td colSpan={6} className="admin-muted" style={{ textAlign: "center", padding: 24 }}>
                  No requests
                </td>
              </tr>
            )}
          </tbody>
        </table>
      </div>

      {data && (
        <div className="admin-pager">
          <button
            type="button"
            className="admin-btn admin-btn--sm"
            disabled={page <= 0}
            onClick={() => setPage((p) => Math.max(0, p - 1))}
          >
            Prev
          </button>
          <span className="admin-muted">
            Page {data.number + 1} / {data.totalPages || 1} · {data.totalElements} requests
          </span>
          <button
            type="button"
            className="admin-btn admin-btn--sm"
            disabled={data.number + 1 >= data.totalPages}
            onClick={() => setPage((p) => p + 1)}
          >
            Next
          </button>
        </div>
      )}
    </div>
  );
}
