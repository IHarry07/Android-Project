const { AppError } = require('../utils/errors');

/**
 * 상품 바코드(EAN-13 등)로 상품명을 찾는다.
 * 식품의약품안전처 식품안전나라 Open API "바코드연계제품정보"(C005)를 쓴다. 식품만 들어 있다.
 *  - 인증키는 .env 의 FOODSAFETY_API_KEY. 없으면 503 (앱은 직접 입력으로 안내한다).
 *  - 접속 주소는 고정이고 바코드는 숫자만 받으므로 사용자가 다른 곳으로 접속시킬 수 없다.
 *  - 하루 호출 수가 제한되어 있어서 결과(없음 포함)를 서버 메모리에 하루 동안 보관한다.
 *  - 외부로 보내는 것은 바코드 번호뿐이다. (회원 정보는 보내지 않는다)
 */

const API_BASE = 'https://openapi.foodsafetykorea.go.kr/api';
const SERVICE = 'C005';
const TIMEOUT_MS = 8000;
const CACHE_TTL_MS = 24 * 60 * 60 * 1000;
const CACHE_MAX = 2000;

const cache = new Map(); // barcode -> { at, value }  (value: 결과 객체 또는 null)

/** GTIN(EAN-8, UPC-A 12자리, EAN-13, GTIN-14) 검증. 마지막 자리 검사 숫자까지 맞아야 한다. */
function isValidGtin(code) {
  if (!/^\d+$/.test(code) || ![8, 12, 13, 14].includes(code.length)) return false;
  const digits = code.split('').map(Number);
  const check = digits.pop();
  let sum = 0;
  // 오른쪽(검사 숫자 바로 왼쪽)부터 3, 1, 3, 1 … 을 곱한다.
  for (let i = digits.length - 1, w = 3; i >= 0; i -= 1, w = w === 3 ? 1 : 3) sum += digits[i] * w;
  return (10 - (sum % 10)) % 10 === check;
}

function apiKey() {
  return (process.env.FOODSAFETY_API_KEY || '').trim();
}

function fromCache(code) {
  const hit = cache.get(code);
  if (!hit) return undefined;
  if (Date.now() - hit.at > CACHE_TTL_MS) {
    cache.delete(code);
    return undefined;
  }
  return hit.value;
}

function toCache(code, value) {
  if (cache.size >= CACHE_MAX) cache.delete(cache.keys().next().value);
  cache.set(code, { at: Date.now(), value });
}

/** C005 응답에서 상품 정보를 꺼낸다. 없으면 null. 형식이 이상하면 오류. */
function parseResponse(json, code) {
  const body = json && json[SERVICE];
  const result = body && body.RESULT;
  if (!result) throw new Error('응답 형식이 다릅니다.');
  if (result.CODE === 'INFO-200') return null; // 해당하는 데이터가 없음
  if (result.CODE !== 'INFO-000') throw new Error(`${result.CODE} ${result.MSG || ''}`.trim());
  const rows = Array.isArray(body.row) ? body.row : [];
  // 같은 바코드가 여러 줄이면 생산중단일(END_DT)이 없는(지금 파는) 제품을 먼저 고른다.
  const row = rows.filter((r) => r.BAR_CD === code).sort((a, b) => Boolean(a.END_DT) - Boolean(b.END_DT))[0];
  if (!row || !row.PRDLST_NM) return null;
  return {
    barcode: code,
    productName: String(row.PRDLST_NM).trim().slice(0, 100),
    manufacturer: row.BSSH_NM ? String(row.BSSH_NM).trim().slice(0, 100) : null,
    // 예: "제조일로부터 12개월까지". 날짜가 아니라 안내 문구라서 앱에 참고로만 보여 준다.
    shelfLife: row.POG_DAYCNT ? String(row.POG_DAYCNT).trim().slice(0, 100) : null,
  };
}

async function lookupBarcode(rawCode) {
  const code = String(rawCode || '').trim();
  if (!isValidGtin(code)) throw new AppError(400, 'INVALID_BARCODE', '바코드 번호가 올바르지 않습니다.');
  if (!apiKey()) {
    throw new AppError(503, 'BARCODE_NOT_AVAILABLE', '바코드 조회를 아직 쓸 수 없어요. 이름을 직접 입력해 주세요.');
  }

  let found = fromCache(code);
  if (found === undefined) {
    try {
      const url = `${API_BASE}/${encodeURIComponent(apiKey())}/${SERVICE}/json/1/5/BAR_CD=${code}`;
      const response = await fetch(url, { redirect: 'manual', signal: AbortSignal.timeout(TIMEOUT_MS) });
      if (!response.ok) throw new Error(`HTTP ${response.status}`);
      found = parseResponse(await response.json(), code);
    } catch (err) {
      // 인증키가 로그에 남지 않도록 메시지만 남긴다.
      console.error('바코드 조회 실패:', err.message);
      throw new AppError(502, 'LOOKUP_FAILED', '상품 정보를 가져오지 못했습니다. 이름을 직접 입력해 주세요.');
    }
    toCache(code, found);
  }
  if (!found) {
    throw new AppError(404, 'PRODUCT_NAME_NOT_FOUND', '이 바코드의 상품을 찾지 못했어요. 이름을 직접 입력해 주세요.');
  }
  return found;
}

module.exports = { lookupBarcode, isValidGtin, parseResponse, _cache: cache };
