// 고객센터 문의 (이메일 관련 테스트는 security.test.js)
const { describe, it, before, after } = require('node:test');
const assert = require('node:assert/strict');
const { api, makeUser, newUserBody, startServer, stopServer, pool } = require('./helpers');
const mail = require('../src/services/mailService');
const push = require('../src/services/pushService');
const inquiries = require('../src/services/inquiryService');

before(startServer);
after(stopServer);

describe('고객센터 문의', () => {
  it('문의를 남기고 내 문의 목록과 상세를 본다 (처음엔 답변 대기)', async () => {
    const u = await makeUser();
    const r = await api('POST', '/api/inquiries', { token: u.token, body: { title: '질문 있어요', content: '방을 어떻게 나가나요?' } });
    assert.equal(r.status, 201, JSON.stringify(r.body));
    assert.equal(r.body.inquiry.status, 'WAITING');
    assert.equal(r.body.inquiry.answer, null);
    const list = (await api('GET', '/api/inquiries', { token: u.token })).body.inquiries;
    assert.equal(list.length, 1);
    const one = await api('GET', `/api/inquiries/${r.body.inquiry.inquiryId}`, { token: u.token });
    assert.equal(one.body.inquiry.title, '질문 있어요');
  });

  it('운영자가 답변하면(DB) 답변 완료로 보인다', async () => {
    const u = await makeUser();
    const r = await api('POST', '/api/inquiries', { token: u.token, body: { title: '문의', content: '내용' } });
    const id = r.body.inquiry.inquiryId;
    await pool.query("UPDATE inquiries SET answer = ?, status = 'ANSWERED', answered_at = NOW() WHERE inquiry_id = ?", ['답변드립니다', id]);
    const one = (await api('GET', `/api/inquiries/${id}`, { token: u.token })).body.inquiry;
    assert.equal(one.status, 'ANSWERED');
    assert.equal(one.answer, '답변드립니다');
    assert.ok(one.answeredAt);
  });

  it('새 문의가 오면 운영자 메일로 알린다', async () => {
    const saved = process.env.INQUIRY_NOTIFY_EMAIL;
    process.env.INQUIRY_NOTIFY_EMAIL = 'operator@example.com';
    try {
      mail.outbox.length = 0;
      const u = await makeUser();
      const r = await api('POST', '/api/inquiries', { token: u.token, body: { title: '앱이\n멈춰요', content: '정산 화면에서 멈춰요' } });
      const id = r.body.inquiry.inquiryId;
      // 메일은 응답을 기다리게 하지 않고 뒤에서 보낸다.
      for (let i = 0; i < 50 && mail.outbox.length === 0; i += 1) await new Promise((res) => setTimeout(res, 20));
      assert.equal(mail.outbox.length, 1);
      const m = mail.outbox[0];
      assert.equal(m.to, 'operator@example.com');
      assert.equal(m.subject, `[룸메이드 문의 #${id}] 앱이 멈춰요`);
      assert.match(m.text, /정산 화면에서 멈춰요/);
      assert.match(m.text, new RegExp(`reply ${id} `));
    } finally {
      if (saved === undefined) delete process.env.INQUIRY_NOTIFY_EMAIL; else process.env.INQUIRY_NOTIFY_EMAIL = saved;
    }
  });

  it('운영자가 답변을 등록하면 회원에게 푸시 알림을 보낸다', async () => {
    const u = await makeUser();
    const r = await api('POST', '/api/inquiries', { token: u.token, body: { title: '청소 알림이 안 와요', content: '내용' } });
    const id = r.body.inquiry.inquiryId;
    push.testOutbox.length = 0;
    assert.deepEqual(await inquiries.answer(id, '확인해 볼게요'), { pushed: 0 });
    assert.equal(push.testOutbox.length, 1);
    const p = push.testOutbox[0];
    assert.equal(Number(p.userId), Number(u.userId));
    assert.equal(p.title, '문의에 답변이 달렸어요');
    assert.match(p.body, /청소 알림이 안 와요/);
    assert.equal(p.targetType, 'INQUIRY');
    assert.equal(p.targetId, String(id));
    const one = (await api('GET', `/api/inquiries/${id}`, { token: u.token })).body.inquiry;
    assert.equal(one.status, 'ANSWERED');
    assert.equal(one.answer, '확인해 볼게요');
    // 방이 없어도 앱 안 알림 목록에 남고, 누르면 그 문의로 간다.
    const list = (await api('GET', '/api/notifications', { token: u.token })).body;
    const n = list.notifications.find((x) => x.type === 'INQUIRY_ANSWERED');
    assert.ok(n, JSON.stringify(list));
    assert.equal(n.roomId, null);
    assert.deepEqual(n.target, { type: 'INQUIRY', id: id });
    assert.equal(list.unreadCount, 1);
    // 없는 문의에는 답변하지 않고 알림도 보내지 않는다.
    assert.equal(await inquiries.answer(99999999, '답변'), null);
    assert.equal(push.testOutbox.length, 1);
  });

  it('다른 회원의 문의는 볼 수 없다', async () => {
    const a = await makeUser();
    const b = await makeUser();
    const r = await api('POST', '/api/inquiries', { token: a.token, body: { title: '비밀', content: '내용' } });
    assert.equal((await api('GET', `/api/inquiries/${r.body.inquiry.inquiryId}`, { token: b.token })).status, 404);
    assert.equal((await api('GET', '/api/inquiries', { token: b.token })).body.inquiries.length, 0);
  });

  it('입력 검증, 로그인 필요, 하루 10건 제한', async () => {
    const u = await makeUser();
    assert.equal((await api('POST', '/api/inquiries', { token: u.token, body: { title: '', content: 'x' } })).status, 400);
    assert.equal((await api('POST', '/api/inquiries', { token: u.token, body: { title: 'x', content: '' } })).status, 400);
    assert.equal((await api('POST', '/api/inquiries', { body: { title: 'x', content: 'y' } })).status, 401);
    for (let i = 0; i < 10; i += 1) {
      assert.equal((await api('POST', '/api/inquiries', { token: u.token, body: { title: `문의 ${i}`, content: '내용' } })).status, 201);
    }
    const over = await api('POST', '/api/inquiries', { token: u.token, body: { title: '열한 번째', content: '내용' } });
    assert.equal(over.status, 429);
    assert.equal(over.body.error.code, 'TOO_MANY_INQUIRIES');
  });

  it('탈퇴하면 내 문의가 삭제된다', async () => {
    const u = await makeUser();
    await api('POST', '/api/inquiries', { token: u.token, body: { title: '곧 탈퇴', content: '내용' } });
    assert.equal((await api('DELETE', '/api/users/me', { token: u.token, body: { password: 'password1' } })).status, 200);
    const [rows] = await pool.query('SELECT 1 FROM inquiries WHERE user_id = ?', [u.userId]);
    assert.equal(rows.length, 0);
  });
});