import i18n from '../i18n/index.js';
import { localePath } from './localeRoutes.js';

function currentLocale() {
  return i18n.language?.startsWith('es') ? 'es' : 'en';
}

/**
 * Primary in-app link for a notification row or push toast.
 */
export function notificationActionPath(notification) {
  const loc = currentLocale();
  if (!notification) return localePath(loc, '/notifications');
  if (notification.type === 'TEACHER_APPLY') {
    const raw = notification.metadata?.path;
    const path = typeof raw === 'string' && raw.startsWith('/') ? raw : '/teachers';
    return localePath(loc, path);
  }
  if (notification.type === 'TEACHER_APPLICATION_REVIEW_REQUESTED') {
    // Admin console lives outside the locale tree.
    const id = notification.metadata?.applicationId;
    return id != null ? `/admin/teacher-applications/${id}` : '/admin/teacher-applications';
  }
  if (notification.type === 'TEACHER_APPLICATION_APPROVED') {
    return localePath(loc, '/teacher');
  }
  if (notification.type?.startsWith('TEACHER_APPLICATION_')) {
    return localePath(loc, '/teacher/apply');
  }
  if (notification.type === 'ACHIEVEMENT_UNLOCKED') {
    return localePath(loc, '/perfil/achievements');
  }
  if (notification.type === 'NEW_CHALLENGE_PUBLISHED') {
    const cid = notification.metadata?.challengeId;
    if (cid != null) {
      return localePath(loc, `/challenges/${cid}`);
    }
    return localePath(loc, '/challenges');
  }
  if (notification.type === 'FRIEND_POST_PUBLISHED') {
    return localePath(loc, '/social');
  }
  const sid = notification.metadata?.submissionId;
  if (sid != null) {
    return localePath(loc, `/submissions/${sid}`);
  }
  return localePath(loc, '/notifications');
}

export function notificationActionLabel(notification) {
  const t = i18n.getFixedT(null, 'notifications');
  if (!notification) return t('actions.open');
  if (notification.type === 'TEACHER_APPLY') {
    return t('actions.becomeTeacher');
  }
  if (notification.type === 'TEACHER_APPLICATION_REVIEW_REQUESTED') {
    return t('actions.reviewTeacherRequest');
  }
  if (notification.type === 'TEACHER_APPLICATION_APPROVED') {
    return t('actions.openTeacherArea');
  }
  if (notification.type?.startsWith('TEACHER_APPLICATION_')) {
    return t('actions.viewTeacherRequest');
  }
  if (notification.type === 'ACHIEVEMENT_UNLOCKED') {
    return t('actions.seeMore');
  }
  if (notification.type === 'NEW_CHALLENGE_PUBLISHED') {
    return t('actions.viewChallenge');
  }
  if (notification.type === 'FRIEND_POST_PUBLISHED') {
    return t('actions.viewFeed');
  }
  const sid = notification.metadata?.submissionId;
  if (sid != null) {
    return t('actions.viewSubmission');
  }
  return t('actions.openInbox');
}
