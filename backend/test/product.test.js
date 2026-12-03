const { describe, it, before, after } = require('node:test');
const assert = require('node:assert/strict');

const { api, makeUser, startServer, stopServer } = require('./helpers');
const { parseAllowedUrl, extractProductName } = require('../src/services/productLookup');

before(startServer);
after(stopServer);

describe('상품명 조회(QR) 주소 검사', () => {
  it('허용한 https 주소만 통과한다', () => {
    assert.ok(parseAllowedUrl('https://hpimg.gsretail.com/abc?x=1'));
    assert.equal(parseAllowedUrl('http://hpimg.gsretail.com/abc').href, 'https://hpimg.gsretail.com/abc'); // http 는 https 로
    assert.equal(parseAllowedUrl('http://hpimg.gsretail.com:8080/abc'), null); // 다른 포트
    assert.equal(parseAllowedUrl('ftp://hpimg.gsretail.com/abc'), null);
    assert.equal(parseAllowedUrl('https://hpimg.gsretail.com.evil.com/abc'), null); // 비슷한 호스트
    assert.equal(parseAllowedUrl('https://evil.com/hpimg.gsretail.com'), null);
    assert.equal(parseAllowedUrl('https://user:pw@hpimg.gsretail.com/abc'), null); // 계정 정보
    assert.equal(parseAllowedUrl('https://hpimg.gsretail.com:8443/abc'), null); // 다른 포트
    assert.equal(parseAllowedUrl('https://127.0.0.1/abc'), null);
    assert.equal(parseAllowedUrl('https://169.254.169.254/latest/meta-data'), null);
    assert.equal(parseAllowedUrl('not a url'), null);
  });

  it('상품명 추출: og:title 우선, 사이트 이름만 있는 제목은 무시', () => {
    assert.equal(
      extractProductName('<meta property="og:title" content="신선 우유 &amp; 900ml"><title>다른 제목</title>'),
      '신선 우유 & 900ml',
    );
    assert.equal(extractProductName('<title>GS리테일</title>'), null);
    assert.equal(extractProductName('<title> 두부 </title>'), '두부');
    assert.equal(extractProductName('<html></html>'), null);
  });
});

describe('GET /api/products/lookup', () => {
  it('로그인 없이는 거절한다', async () => {
    const r = await api('GET', '/api/products/lookup?url=https://hpimg.gsretail.com/abc');
    assert.equal(r.status, 401);
  });

  it('주소가 없거나 허용되지 않으면 외부에 접속하지 않고 400', async () => {
    const u = await makeUser();
    const none = await api('GET', '/api/products/lookup', { token: u.token });
    assert.equal(none.status, 400);

    for (const bad of ['http://evil.example/a', 'https://evil.example/a', 'https://127.0.0.1/a', 'zzz']) {
      const r = await api('GET', `/api/products/lookup?url=${encodeURIComponent(bad)}`, { token: u.token });
      assert.equal(r.status, 400, bad);
      assert.equal(r.body.error.code, 'UNSUPPORTED_QR', bad);
    }
  });
});

describe('바코드로 상품명 조회 (식품안전나라 C005)', () => {
  const barcode = require('../src/services/barcodeLookup');
  const realFetch = global.fetch;
  const OK = (rows) => ({ C005: { total_count: String(rows.length), row: rows, RESULT: { CODE: 'INFO-000', MSG: '정상처리되었습니다.' } } });
  const NONE = { C005: { total_count: '0', RESULT: { CODE: 'INFO-200', MSG: '해당하는 데이터가 없습니다.' } } };

  // 외부 API 대신 가짜 응답을 준다. 테스트 서버(127.0.0.1)로 가는 요청은 그대로 보낸다.
  let calls = [];
  const fakeApi = (json) => {
    calls = [];
    global.fetch = async (url, opts) => {
      if (String(url).startsWith('https://openapi.foodsafetykorea.go.kr/')) {
        calls.push(String(url));
        return new Response(JSON.stringify(json), { status: 200, headers: { 'Content-Type': 'application/json' } });
      }
      return realFetch(url, opts);
    };
  };
  // 개발 PC의 .env 에 실제 인증키가 있어도 테스트는 키를 직접 정해서 쓰고, 끝나면 원래 값으로 돌려 둔다.
  const realKey = process.env.FOODSAFETY_API_KEY;
  delete process.env.FOODSAFETY_API_KEY;
  const restore = () => {
    global.fetch = realFetch;
    delete process.env.FOODSAFETY_API_KEY;
    barcode._cache.clear();
  };
  after(() => { if (realKey !== undefined) process.env.FOODSAFETY_API_KEY = realKey; });

  it('바코드 검사 숫자까지 맞아야 한다 (EAN-13, EAN-8, UPC-A)', () => {
    assert.equal(barcode.isValidGtin('8805522061018'), true);
    assert.equal(barcode.isValidGtin('8805522061019'), false, '검사 숫자가 틀림');
    assert.equal(barcode.isValidGtin('96385074'), true, 'EAN-8');
    assert.equal(barcode.isValidGtin('036000291452'), true, 'UPC-A');
    assert.equal(barcode.isValidGtin('12345'), false);
    assert.equal(barcode.isValidGtin('88055220610a8'), false);
  });

  it('인증키가 없으면 503, 잘못된 번호는 외부에 묻지 않고 400', async () => {
    const u = await makeUser();
    try {
      fakeApi(NONE);
      const noKey = await api('GET', '/api/products/barcode?code=8805522061018', { token: u.token });
      assert.equal(noKey.status, 503);
      assert.equal(noKey.body.error.code, 'BARCODE_NOT_AVAILABLE');
      process.env.FOODSAFETY_API_KEY = 'test-key';
      const bad = await api('GET', '/api/products/barcode?code=8805522061019', { token: u.token });
      assert.equal(bad.status, 400);
      assert.equal((await api('GET', '/api/products/barcode?code=abc', { token: u.token })).status, 400);
      assert.equal(calls.length, 0, '외부 API를 부르지 않았다');
      assert.equal((await api('GET', '/api/products/barcode?code=8805522061018')).status, 401, '로그인 필요');
    } finally { restore(); }
  });

  it('찾으면 상품명·제조사·소비기한 안내를 주고, 같은 바코드는 하루 동안 다시 묻지 않는다', async () => {
    const u = await makeUser();
    try {
      process.env.FOODSAFETY_API_KEY = 'test-key';
      fakeApi(OK([
        { BAR_CD: '8805522061018', PRDLST_NM: '옛날 제품', BSSH_NM: 'A', POG_DAYCNT: '6개월', END_DT: '20200217' },
        { BAR_CD: '8805522061018', PRDLST_NM: '유기농 부침가루', BSSH_NM: '사조동아원(주)', POG_DAYCNT: '제조일로부터 12개월까지', END_DT: '' },
      ]));
      const r = await api('GET', '/api/products/barcode?code=8805522061018', { token: u.token });
      assert.equal(r.status, 200, JSON.stringify(r.body));
      assert.deepEqual(r.body, { barcode: '8805522061018', productName: '유기농 부침가루', manufacturer: '사조동아원(주)', shelfLife: '제조일로부터 12개월까지' });
      assert.ok(calls[0].includes('/C005/json/') && calls[0].endsWith('BAR_CD=8805522061018'));
      await api('GET', '/api/products/barcode?code=8805522061018', { token: u.token });
      assert.equal(calls.length, 1, '두 번째는 저장해 둔 결과를 쓴다');
    } finally { restore(); }
  });

  it('없는 바코드는 404, 외부 API 오류는 502 (인증키는 응답에 나오지 않는다)', async () => {
    const u = await makeUser();
    try {
      process.env.FOODSAFETY_API_KEY = 'secret-test-key';
      fakeApi(NONE);
      const none = await api('GET', '/api/products/barcode?code=96385074', { token: u.token });
      assert.equal(none.status, 404);
      assert.equal(none.body.error.code, 'PRODUCT_NAME_NOT_FOUND');
      fakeApi({ C005: { RESULT: { CODE: 'ERROR-500', MSG: '서버 오류' } } });
      const fail = await api('GET', '/api/products/barcode?code=036000291452', { token: u.token });
      assert.equal(fail.status, 502);
      assert.ok(!JSON.stringify(fail.body).includes('secret-test-key'));
    } finally { restore(); }
  });
});
