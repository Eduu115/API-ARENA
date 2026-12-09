



import { getApiBaseUrl } from "./apiBase.js";

const AUTH_STORAGE_KEY = "apiarena_auth";

const getBaseUrl = getApiBaseUrl;

/**
 * Do not attach a stored Bearer token — avoids 403 on login/register when an old JWT is expired or invalid.
 */
function isPublicAuthPath(path) {
    const p = (path.split("?")[0] || "").replace(/\/$/, "") || "/";
    return (
        p === "/api/auth/register" ||
        p === "/api/auth/login" ||
        p === "/api/auth/refresh" ||
        p === "/api/auth/verify-email" ||
        p === "/api/auth/resend-verification" ||
        p === "/api/auth/forgot-password" ||
        p === "/api/auth/reset-password" ||
        p === "/api/auth/admin/2fa/enroll" ||
        p === "/api/auth/admin/2fa/verify" ||
        p === "/api/auth/2fa/email/send" ||
        p === "/api/auth/2fa/email/verify"
    );
}





function getStoredTokens() {


    try {


        const raw = localStorage.getItem(AUTH_STORAGE_KEY);


        if (!raw) return null;


        const data = JSON.parse(raw);


        if (data?.accessToken) return { accessToken: data.accessToken, refreshToken: data.refreshToken ?? null };


        return null;


    } catch {


        return null;


    }


}





function setStoredTokens(accessToken, refreshToken = null) {


    try {


        localStorage.setItem(


            AUTH_STORAGE_KEY,


            JSON.stringify({ accessToken, refreshToken })


        );


    } catch (e) {


        console.error("Error saving tokens:", e);


    }


}





function clearStoredTokens() {


    try {


        localStorage.removeItem(AUTH_STORAGE_KEY);


    } catch { }


}





/**


 * Extract backend error message from response body.


 * - ErrorResponse: { status, message, timestamp }


 * - Validation: { fieldName: "message", ... }


 */


async function getErrorMessage(res, body) {


    if (body?.message) return body.message;


    if (body?.detail) return body.detail;


    if (typeof body === "object" && body !== null && !Array.isArray(body)) {


        const first = Object.values(body)[0];


        if (typeof first === "string") return first;


        const parts = Object.entries(body).map(([k, v]) => `${k}: ${v}`);


        if (parts.length) return parts.join(". ");


    }


    return res.statusText || "Request error";


}





async function request(path, options = {}) {


    const base = getBaseUrl();


    const url = `${base}${path.startsWith("/") ? path : `/${path}`}`;


    const tokens = getStoredTokens();


    const headers = {


        "Content-Type": "application/json",


        ...options.headers,


    };


    if (isPublicAuthPath(path)) {


        delete headers.Authorization;


    } else if (tokens?.accessToken && !headers.Authorization) {


        headers.Authorization = `Bearer ${tokens.accessToken}`;


    }


    const res = await fetch(url, { ...options, headers });


    let body = null;


    const ct = res.headers.get("Content-Type") || "";


    if (ct.includes("application/json")) {


        try {


            body = await res.json();


        } catch { }


    }


    if (!res.ok) {


        const message = await getErrorMessage(res, body);


        const err = new Error(message);


        err.status = res.status;


        err.body = body;


        if (body?.code) err.code = body.code;


        throw err;


    }


    return body;


}





/**


 * Login. Body: { email, password }.


 * Devuelve { user, accessToken, refreshToken }.


 */


export async function login(credentials) {


    const data = await request("/api/auth/login", {


        method: "POST",


        body: JSON.stringify({


            email: credentials.email?.trim(),


            password: credentials.password,
            turnstileToken: credentials.turnstileToken ?? null,


        }),


    });


    if (data?.accessToken) {


        setStoredTokens(data.accessToken, data.refreshToken ?? null);


    }


    return data;


}





/**


 * Register. Body: { username, email, password, role? }.


 * Devuelve { user, accessToken, refreshToken }.


 */


export async function register(payload) {


    const data = await request("/api/auth/register", {


        method: "POST",


        body: JSON.stringify({


            username: payload.username?.trim(),


            email: payload.email?.trim(),


            password: payload.password,


            role: payload.role ?? null,


            dateOfBirth: payload.dateOfBirth ?? null,


            acceptTerms: payload.acceptTerms ?? false,
            turnstileToken: payload.turnstileToken ?? null,


        }),


    });


    if (data?.accessToken) {


        setStoredTokens(data.accessToken, data.refreshToken ?? null);


    }


    return data;


}





/**


 * Confirm email using token from the verification link (no auth).


 */


export async function verifyEmailWithToken(token) {


    const q = encodeURIComponent(token);


    return request(`/api/auth/verify-email?token=${q}`, { method: "GET" });


}





/**


 * Request a new verification email (no auth).


 */


export async function resendVerificationEmail(email) {


    return request("/api/auth/resend-verification", {


        method: "POST",


        body: JSON.stringify({ email: email?.trim() }),


    });


}

/**
 * Request a password reset link. Always resolves the same way for privacy.
 */
export async function forgotPassword(email) {
    return request("/api/auth/forgot-password", {
        method: "POST",
        body: JSON.stringify({ email: email?.trim() }),
    });
}

/**
 * Set a new password using the token from the reset email.
 */
export async function resetPassword(token, newPassword) {
    return request("/api/auth/reset-password", {
        method: "POST",
        body: JSON.stringify({ token, newPassword }),
    });
}

/**
 * GDPR portability: fetch the current user's data as a JSON object.
 */
export async function exportMyData() {
    return request("/api/auth/me/export", { method: "GET" });
}

/**
 * Voluntary baja: deactivate the current account without deleting data. Sessions are revoked.
 */
export async function deactivateMyAccount() {
    return request("/api/auth/me/deactivate", { method: "POST" });
}

/**
 * GDPR right to erasure: permanently delete the current account.
 */
export async function deleteMyAccount() {
    return request("/api/auth/me", { method: "DELETE" });
}

/** Voluntary 2FA — begin setup: get a TOTP secret + otpauth URI (QR) for the current user. */
export async function enrollMy2fa() {
    return request("/api/auth/me/2fa/enroll", { method: "POST" });
}

/** Voluntary 2FA — confirm the first code to turn 2FA on. Returns the updated user. */
export async function enableMy2fa(code) {
    return request("/api/auth/me/2fa/enable", {
        method: "POST",
        body: JSON.stringify({ code }),
    });
}

/** Voluntary 2FA — turn 2FA off (requires a current code). Returns the updated user. */
export async function disableMy2fa(code) {
    return request("/api/auth/me/2fa/disable", {
        method: "POST",
        body: JSON.stringify({ code }),
    });
}

/** Email a code to enable or disable email 2FA. purpose is ENABLE or DISABLE. */
export async function sendMyEmail2fa(purpose) {
    return request("/api/auth/me/2fa/email/send", {
        method: "POST",
        body: JSON.stringify({ purpose }),
    });
}

/** Confirm the emailed code and turn email 2FA on. */
export async function enableMyEmail2fa(code) {
    return request("/api/auth/me/2fa/email/enable", {
        method: "POST",
        body: JSON.stringify({ code }),
    });
}

/** Confirm the emailed code and turn email 2FA off. */
export async function disableMyEmail2fa(code) {
    return request("/api/auth/me/2fa/email/disable", {
        method: "POST",
        body: JSON.stringify({ code }),
    });
}

/** Teacher request: prerequisites plus the latest request (or null). */
export async function getMyTeacherApplication() {
    return request("/api/auth/me/teacher-application", { method: "GET" });
}

/** Email a 6-digit code to the institutional address. */
export async function sendTeacherApplicationCode(institutionalEmail) {
    return request("/api/auth/me/teacher-application/email-code", {
        method: "POST",
        body: JSON.stringify({ institutionalEmail }),
    });
}

/** Submit the request with the code sent to the institutional address. */
export async function submitTeacherApplication(payload) {
    return request("/api/auth/me/teacher-application", {
        method: "POST",
        body: JSON.stringify(payload),
    });
}





/**


 * Refresh access token using stored refresh token.


 */


export async function refreshToken() {


    const tokens = getStoredTokens();


    if (!tokens?.refreshToken) {


        clearStoredTokens();


        return null;


    }


    try {


        const data = await request("/api/auth/refresh", {


            method: "POST",


            body: JSON.stringify({ refreshToken: tokens.refreshToken }),


        });


        if (data?.accessToken) {


            setStoredTokens(data.accessToken, data.refreshToken ?? tokens.refreshToken);


            return data;


        }


    } catch {


        clearStoredTokens();


    }


    return null;


}





/**


 * Logout. Revoke refresh token in backend and clear local tokens.


 */


export async function logout() {


    const tokens = getStoredTokens();


    if (tokens?.refreshToken) {


        try {


            await request("/api/auth/logout", {


                method: "POST",


                body: JSON.stringify({ refreshToken: tokens.refreshToken }),


            });


        } catch (_) {


            // Ignore network error; still clear local session.


        }


    }


    clearStoredTokens();


}





/**


 * Get current user (requires a valid access token).


 */


export async function getMe() {


    return request("/api/auth/me", { method: "GET" });


}


/** Achievements for current user (unlocked + locked definitions). */
export async function getMyAchievements() {
    return request("/api/auth/me/achievements", { method: "GET" });
}

/** ISO weekly streak progress for current user. */
export async function getMyWeeklyStreak() {
    return request("/api/auth/me/streak", { method: "GET" });
}


/** Report active browsing seconds (visible tab, not idle). Server caps per request (120s). */
export async function postBrowsingUsage(browsingSecondsDelta) {
    const n = Math.min(120, Math.max(0, Math.floor(Number(browsingSecondsDelta))));
    if (!n) return null;
    return request("/api/auth/me/usage", {
        method: "POST",
        body: JSON.stringify({ browsingSecondsDelta: n }),
    });
}





/**


 * Update current user profile. Body follows backend UpdateProfileRequest.


 */


export async function updateProfile(profileData) {


    return request("/api/auth/me", {


        method: "PUT",


        body: JSON.stringify(profileData),


    });


}

export async function completeProfileCompliance({ dateOfBirth, acceptTerms }) {
    return request("/api/auth/me/profile-compliance", {
        method: "PUT",
        body: JSON.stringify({ dateOfBirth, acceptTerms: !!acceptTerms }),
    });
}





/**


 * Check whether there are stored tokens (without server validation).


 */


export function hasStoredSession() {


    return !!getStoredTokens()?.accessToken;


}





export async function getUserPublicProfile(userId) {
    const base = getBaseUrl();
    const res = await fetch(`${base}/api/auth/users/${userId}/profile`);
    if (!res.ok) throw new Error(`HTTP ${res.status}`);
    return res.json();
}

export async function getUserPublicAchievements(userId) {
    const base = getBaseUrl();
    const res = await fetch(`${base}/api/auth/users/${userId}/achievements`);
    if (!res.ok) throw new Error(`HTTP ${res.status}`);
    return res.json();
}

/** Global ELO ranking (students with ≥3 completed challenges). */
export async function getEloLeaderboard() {
    const base = getBaseUrl();
    let res;
    try {
        res = await fetch(`${base}/api/auth/leaderboard/elo`);
    } catch {
        throw new Error("Leaderboard service unavailable");
    }
    if (!res.ok) throw new Error(`Leaderboard request failed (${res.status})`);
    return res.json();
}

/** Global level / XP ranking. */
export async function getLevelLeaderboard() {
    const base = getBaseUrl();
    let res;
    try {
        res = await fetch(`${base}/api/auth/leaderboard/level`);
    } catch {
        throw new Error("Leaderboard service unavailable");
    }
    if (!res.ok) throw new Error(`Leaderboard request failed (${res.status})`);
    return res.json();
}

/** Collectible profile badges for the current user (unlock + display status). */
export async function getMyBadges() {
    const base = getBaseUrl();
    const tokens = getStoredTokens();
    const res = await fetch(`${base}/api/auth/me/badges`, {
        headers: {
            'Content-Type': 'application/json',
            ...(tokens?.accessToken ? { Authorization: `Bearer ${tokens.accessToken}` } : {}),
        },
    });
    if (!res.ok) throw new Error(`HTTP ${res.status}`);
    return res.json();
}

/** Update which unlocked badges appear on the public profile (max 5). */
export async function updateDisplayedBadges(codes) {
    const base = getBaseUrl();
    const tokens = getStoredTokens();
    const res = await fetch(`${base}/api/auth/me/badges/display`, {
        method: 'PUT',
        headers: {
            'Content-Type': 'application/json',
            ...(tokens?.accessToken ? { Authorization: `Bearer ${tokens.accessToken}` } : {}),
        },
        body: JSON.stringify({ codes }),
    });
    if (!res.ok) {
        const body = await res.json().catch(() => null);
        throw new Error(body?.message || body?.detail || `HTTP ${res.status}`);
    }
    return res.json();
}

/** Badges a user chose to display on their public profile. */
export async function getUserPublicBadges(userId) {
    const base = getBaseUrl();
    const res = await fetch(`${base}/api/auth/users/${userId}/badges`);
    if (!res.ok) throw new Error(`HTTP ${res.status}`);
    return res.json();
}

/** ADMIN 2FA step 1: get a TOTP secret to add to an authenticator app. */
export async function enrollAdmin2fa(pendingToken) {
    return request("/api/auth/admin/2fa/enroll", {
        method: "POST",
        body: JSON.stringify({ pendingToken }),
    });
}

/** Email a one-time login code for the pending 2FA step. */
export async function sendLoginEmail2fa(pendingToken) {
    return request("/api/auth/2fa/email/send", {
        method: "POST",
        body: JSON.stringify({ pendingToken }),
    });
}

/** Finish login with an email code; on success stores the real tokens. */
export async function verifyLoginEmail2fa(pendingToken, code) {
    const data = await request("/api/auth/2fa/email/verify", {
        method: "POST",
        body: JSON.stringify({ pendingToken, code }),
    });
    if (data?.accessToken) {
        setStoredTokens(data.accessToken, data.refreshToken ?? null);
    }
    return data;
}

/** ADMIN 2FA step 2: verify the TOTP code; on success stores the real tokens. */
export async function verifyAdmin2fa(pendingToken, code) {
    const data = await request("/api/auth/admin/2fa/verify", {
        method: "POST",
        body: JSON.stringify({ pendingToken, code }),
    });
    if (data?.accessToken) {
        setStoredTokens(data.accessToken, data.refreshToken ?? null);
    }
    return data;
}

export {
    getStoredTokens,
    setStoredTokens,
    clearStoredTokens,
    getBaseUrl,
};