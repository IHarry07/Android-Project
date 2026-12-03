const { pool } = require('../config/db');
const { AppError } = require('../utils/errors');
const mail = require('./mailService');
const push = require('./pushService');
const notifications = require('./notificationService');

/**
 * 고객센터 문의: 회원이 제목과 내용을 남기면 운영자가 서버의 scripts/inquiry.js 로 답변한다.
 *  - 새 문의가 오면 운영자 메일(INQUIRY_NOTIFY_EMAIL, 없으면 SMTP_USER)로 알린다.
 *  - 답변을 등록하면 그 회원의 앱 안 알림 목록에 남기고 폰으로 푸시 알림을 보낸다.
 *  - 회원은 자기 문의와 답변만 볼 수 있다.
 *  - 도배를 막으려고 하루(24시간)에 10건까지만 남길 수 있다.
 *  - 회원이 탈퇴하면 그 회원의 문의는 삭제된다.
 */

const DAILY_LIMIT = 10;

const format = (r) => ({
  inquiryId: r.inquiry_id,
  title: r.title,
  content: r.content,
  status: r.status,
  answer: r.answer,
  answeredAt: r.answered_at,
  createdAt: r.created_at,
});

async function create(userId, { title, content }) {
  const [[{ n }]] = await pool.query(
    'SELECT COUNT(*) AS n FROM inquiries WHERE user_id = ? AND created_at > DATE_SUB(NOW(), INTERVAL 1 DAY)',
    [userId],
  );
  if (n >= DAILY_LIMIT) {
    throw new AppError(429, 'TOO_MANY_INQUIRIES', `문의는 하루에 ${DAILY_LIMIT}건까지 남길 수 있어요. 내일 다시 남겨 주세요.`);
  }
  const [result] = await pool.query('INSERT INTO inquiries (user_id, title, content) VALUES (?, ?, ?)', [userId, title, content]);
  const inquiry = await get(userId, result.insertId);
  notifyOperator(userId, inquiry);
  return inquiry;
}

const pad = (n) => String(n).padStart(2, '0');
const stamp = (d) => {
  const t = new Date(d);
  return `${t.getFullYear()}-${pad(t.getMonth() + 1)}-${pad(t.getDate())} ${pad(t.getHours())}:${pad(t.getMinutes())}`;
};

/** 새 문의를 운영자 메일로 알린다. 보내지 못해도 문의 등록은 실패시키지 않는다. */
async function notifyOperator(userId, inquiry) {
  const to = process.env.INQUIRY_NOTIFY_EMAIL || process.env.SMTP_USER;
  if (!to || !mail.canSend()) return;
  try {
    const [[u]] = await pool.query('SELECT nickname, login_id FROM users WHERE user_id = ?', [userId]);
    const oneLine = inquiry.title.replace(/\s+/g, ' ');
    await mail.send({
      to,
      subject: `[룸메이드 문의 #${inquiry.inquiryId}] ${oneLine}`,
      text: [
        '새 고객센터 문의가 들어왔어요.',
        '',
        `번호: #${inquiry.inquiryId}`,
        `작성: ${u ? `${u.nickname}(${u.login_id})` : '알 수 없음'}`,
        `시각: ${stamp(inquiry.createdAt)}`,
        `제목: ${oneLine}`,
        '',
        inquiry.content,
        '',
        '---',
        '답변은 서버에서 등록해요. (cd /opt/roomade/backend)',
        `  sudo -u roomade node scripts/inquiry.js reply ${inquiry.inquiryId} "답변 내용"`,
        '답변을 등록하면 회원의 폰으로 알림이 가요.',
      ].join('\n'),
    });
  } catch (e) {
    console.error('문의 알림 메일 발송 실패:', e.message);
  }
}

/**
 * 운영자 답변 등록(scripts/inquiry.js). 이미 답변한 문의면 답변을 바꾼다.
 * 답변이 등록되면 회원 폰으로 푸시를 보낸다. 돌려주는 값: null(문의 없음) 또는 { pushed: 보낸 기기 수 }
 */
async function answer(inquiryId, text) {
  const [r] = await pool.query(
    "UPDATE inquiries SET answer = ?, status = 'ANSWERED', answered_at = NOW() WHERE inquiry_id = ?", [text, inquiryId]);
  if (!r.affectedRows) return null;
  const [[q]] = await pool.query('SELECT user_id, title FROM inquiries WHERE inquiry_id = ?', [inquiryId]);
  const title = '문의에 답변이 달렸어요';
  const body = `'${q.title.length > 40 ? `${q.title.slice(0, 40)}…` : q.title}' 문의에 운영자 답변이 등록됐어요. 눌러서 확인해 보세요.`;
  // 앱 안 알림 목록에도 남긴다. (방과 상관없는 알림이라 room_id 없음) 답변을 고치면 새 알림이 간다.
  await notifications.createNotifications(pool, [{
    userId: q.user_id, roomId: null, type: 'INQUIRY_ANSWERED', title, body,
    targetType: 'INQUIRY', targetId: inquiryId, dedupeKey: `INQUIRY_ANSWERED:${inquiryId}:${Date.now()}`,
  }], { push: false });
  // 관리 스크립트는 바로 끝나므로 푸시는 기다렸다가 보낸 기기 수를 알려 준다.
  const pushed = await push.sendToUser(q.user_id, { title, body, targetType: 'INQUIRY', targetId: inquiryId });
  return { pushed };
}

async function list(userId) {
  const [rows] = await pool.query('SELECT * FROM inquiries WHERE user_id = ? ORDER BY inquiry_id DESC LIMIT 100', [userId]);
  return rows.map(format);
}

async function get(userId, inquiryId) {
  const [rows] = await pool.query('SELECT * FROM inquiries WHERE inquiry_id = ? AND user_id = ?', [inquiryId, userId]);
  if (!rows[0]) throw new AppError(404, 'INQUIRY_NOT_FOUND', '문의를 찾을 수 없습니다.');
  return format(rows[0]);
}

module.exports = { create, list, get, answer };