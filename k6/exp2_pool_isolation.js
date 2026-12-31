import http from 'k6/http';
import { check, sleep } from 'k6';
import { Counter, Trend } from 'k6/metrics';

const STRATEGY = __ENV.STRATEGY || 'v2';
const BASE_URL = __ENV.BASE_URL || 'http://localhost:8080';
const TOTAL_QUANTITY = Number(__ENV.TOTAL_QUANTITY || 100);

http.setResponseCallback(http.expectedStatuses(200, 201, 409));

const orderReadDuration = new Trend('order_read_duration', true);
const orderReadErrors = new Counter('order_read_errors');
const couponUnexpectedErrors = new Counter('coupon_unexpected_errors');

export const options = {
    scenarios: {
        coupon_rush: {
            executor: 'constant-vus',
            exec: 'rushCoupon',
            vus: 80,
            duration: '15s',
        },
        order_read: {
            executor: 'constant-vus',
            exec: 'readOrder',
            vus: 5,
            duration: '15s',
        },
    },
};

export function setup() {
    const headers = { 'Content-Type': 'application/json' };

    // 1. 일반 조회 대상 주문 1건 생성 + 응답 검증
    const productRes = http.post(
        `${BASE_URL}/api/v1/products`,
        JSON.stringify({ name: `k6-조회테스트상품-${STRATEGY}`, price: 50000, stockQuantity: 10 }),
        { headers }
    );
    if (productRes.status !== 201) {
        throw new Error(`상품 생성 실패: status=${productRes.status}, body=${productRes.body}`);
    }
    const productId = productRes.json().id;

    const orderRes = http.post(
        `${BASE_URL}/api/v1/orders?strategy=v2`,
        JSON.stringify({ userId: 999999, productId, userCouponId: null, quantity: 1 }),
        { headers }
    );
    if (orderRes.status !== 201) {
        throw new Error(`주문 생성 실패: status=${orderRes.status}, body=${orderRes.body}`);
    }
    const orderBody = orderRes.json();
    const orderId = orderBody.orderId || orderBody.id;
    if (!orderId) {
        throw new Error(`주문 ID 추출 실패: body=${orderRes.body}`);
    }

    // 2. 선착순 경합용 쿠폰 생성 (기본 100매: 실제 선착순처럼 초반 소진 후 대량 폭주 재현)
    const couponRes = http.post(
        `${BASE_URL}/api/v1/coupons`,
        JSON.stringify({ name: `k6-격리테스트-${STRATEGY}`, totalQuantity: TOTAL_QUANTITY, discountAmount: 5000 }),
        { headers }
    );
    if (couponRes.status !== 201) {
        throw new Error(`쿠폰 생성 실패: status=${couponRes.status}, body=${couponRes.body}`);
    }
    const couponId = couponRes.json().id;

    console.log(`[SETUP] strategy=${STRATEGY}, couponId=${couponId}, totalQuantity=${TOTAL_QUANTITY}, orderId=${orderId}`);
    return { couponId, orderId };
}

export function rushCoupon(data) {
    const userId = 1000000 + __VU * 100000 + __ITER;
    const res = http.post(
        `${BASE_URL}/api/v1/coupons/${data.couponId}/issue?strategy=${STRATEGY}`,
        JSON.stringify({ userId }),
        { headers: { 'Content-Type': 'application/json' } }
    );
    if (res.status !== 200 && res.status !== 409) {
        couponUnexpectedErrors.add(1);
    }
}

export function readOrder(data) {
    const res = http.get(`${BASE_URL}/api/v1/orders/${data.orderId}`);
    orderReadDuration.add(res.timings.duration);
    if (res.status !== 200) {
        orderReadErrors.add(1);
    }
    check(res, {
        'order read status is 200': (r) => r.status === 200,
    });
    sleep(0.05);
}