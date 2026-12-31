import http from 'k6/http';
import exec from 'k6/execution';
import { check } from 'k6';
import { Counter } from 'k6/metrics';

const STRATEGY = __ENV.STRATEGY || 'v2';
const BASE_URL = __ENV.BASE_URL || 'http://localhost:8080';
const TOTAL_QUANTITY = Number(__ENV.TOTAL_QUANTITY || 100);

// 200(발급 성공), 201(생성), 409(소진·중복 등 정상 비즈니스 거절)은 정상 응답으로 분류하고 5xx·타임아웃만 실패율로 집계
http.setResponseCallback(http.expectedStatuses(200, 201, 409));

const issuedCount = new Counter('coupon_issued_200');
const rejectedCount = new Counter('coupon_rejected_409');
const serverErrorCount = new Counter('coupon_error_5xx');

export const options = {
    scenarios: {
        coupon_rush: {
            executor: 'shared-iterations',
            vus: 100,
            iterations: 2000,
            maxDuration: '90s',
        },
    },
};

export function setup() {
    const payload = JSON.stringify({
        name: `k6-선착순-${STRATEGY}`,
        totalQuantity: TOTAL_QUANTITY,
        discountAmount: 5000,
    });

    const res = http.post(`${BASE_URL}/api/v1/coupons`, payload, {
        headers: { 'Content-Type': 'application/json' },
    });

    if (res.status !== 201) {
        throw new Error(`쿠폰 생성 실패: status=${res.status}, body=${res.body}`);
    }

    const coupon = res.json();
    console.log(`[SETUP] strategy=${STRATEGY}, couponId=${coupon.id}, totalQuantity=${coupon.totalQuantity}`);
    return { couponId: coupon.id };
}

export default function (data) {
    // 모든 요청에 서로 다른 userId(1 ~ 2000) 부여
    const userId = exec.scenario.iterationInTest + 1;
    const payload = JSON.stringify({ userId });

    const res = http.post(
        `${BASE_URL}/api/v1/coupons/${data.couponId}/issue?strategy=${STRATEGY}`,
        payload,
        {
            headers: { 'Content-Type': 'application/json' },
            tags: { endpoint: 'issue_coupon', strategy: STRATEGY },
        }
    );

    if (res.status === 200) {
        issuedCount.add(1);
    } else if (res.status === 409) {
        rejectedCount.add(1);
    } else {
        serverErrorCount.add(1);
    }

    check(res, {
        'status is 200 or 409': (r) => r.status === 200 || r.status === 409,
    });
}