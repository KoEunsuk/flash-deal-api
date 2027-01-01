# flash-deal-api

선착순 쿠폰 발급 및 한정 수량 상품 주문 환경에서 발생하는 동시성 문제를 재현하고, **5단계 동시성 제어 전략(`v1`~`v5`)**의 정합성·처리량(TPS)·응답 지연(p95)·DB 커넥션 풀 격리 효과를 동일 조건으로 비교 검증한 백엔드 프로젝트입니다.

---

## 1. 프로젝트 목적

- 락이 없는 상태에서 발생하는 **갱신 손실(Lost Update)**과 **MySQL InnoDB 외래키 승격 데드락(`ErrorCode: 1213`)**을 통합 테스트로 직접 재현
- 전략 패턴(`?strategy=v1|v2|v3|v4|v5`)으로 기존 코드를 덮어쓰지 않고 동일 스키마·동일 부하 조건에서 각 락 전략의 트레이드오프를 수치로 비교
- 단일 API 처리량뿐 아니라, 선착순 폭주 시 **무관한 일반 조회 API(`GET /api/v1/orders/{id}`)로 장애가 전파되는 커넥션 풀 고갈 현상**과 격리 방안을 k6 부하 테스트로 검증

---

## 2. 기술 스택 및 실행 환경

| 구분 | 구성 |
|---|---|
| **Language / Framework** | Java 21, Spring Boot 4.1.4, Spring Data JPA (Hibernate 7.4) |
| **Database / Cache** | MySQL 8.0 (`REPEATABLE_READ`), Redis 7 (Docker Compose) |
| **Concurrency / Lock** | JPA `@Lock(PESSIMISTIC_WRITE)`, `@Version`, Redisson 4.9.0, Redis Lua Script |
| **Test / Benchmark** | JUnit 5, AssertJ, k6 |

---

## 3. 도메인 구조 및 API 명세

### 테이블 구조 (4 Tables)
- `coupons`: 선착순 쿠폰 메타 정보 (`total_quantity`, `issued_quantity`, `discount_amount`, `version`)
- `user_coupons`: 유저별 발급 이력 (`uk_user_coupon (user_id, coupon_id)` 복합 유니크 제약조건, `status`, `version`)
- `products`: 한정 수량 상품 (`price`, `stock_quantity`, `version`)
- `orders`: 주문 내역 (`product_id`, `user_coupon_id`, `quantity`, `total_price`, `final_price`)

### 주요 API
| Method | Endpoint | 설명 |
|---|---|---|
| `POST` | `/api/v1/coupons` | 쿠폰 생성 (생성 시 `coupon:{id}:total` Redis 캐싱) |
| `POST` | `/api/v1/coupons/{couponId}/issue?strategy=v1~v5` | 선착순 쿠폰 발급 (전략 선택) |
| `POST` | `/api/v1/products` | 상품 등록 |
| `POST` | `/api/v1/orders?strategy=v1~v4` | 상품 주문 및 쿠폰 적용 (전략 선택) |
| `GET` | `/api/v1/orders/{orderId}` | 주문 단건 조회 (커넥션 풀 격리 실험 대상 API) |

---

## 4. 동시성 제어 전략 (`v1` ~ `v5`)

| 전략 | 방식 | 핵심 설계 |
|---|---|---|
| **v1** | 락 없음 (Baseline) | 단순 조회 후 갱신. 초과 발급·갱신 손실·데드락 재현용 기준선 |
| **v2** | DB 비관적 락 (`FOR UPDATE`) | 부모 행(`coupons`, `products`)에 X-Lock 선획득 후 `exists` 조회. 주문 시 `Product → UserCoupon` 순서 고정 |
| **v3** | DB 낙관적 락 (`@Version`) | 재시도 Facade와 `@Transactional` Worker 빈 분리(지터 백오프). 자식 `INSERT` 전 부모 `flush()` 선실행 |
| **v4** | Redis 분산 락 (Redisson) | Pub/Sub 기반 락을 `@Transactional(REQUIRES_NEW)` 바깥에 배치해 커밋 완료 후 해제 보장 (`isHeldByCurrentThread` 방어) |
| **v5** | Redis Lua Script *(쿠폰)* | `SISMEMBER` → `SCARD` → `SADD`를 1 RTT 원자 연산으로 처리해 탈락·중복 요청의 DB 진입 차단. 당첨자만 원자적 `UPDATE` 저장, DB 장애 시 `SREM` 보상 롤백 |

---

## 5. 정합성 검증 결과 (JUnit 통합 테스트)

### A. 선착순 쿠폰 발급 (목표 30매 / 동시 요청 100명, 스레드풀 32)
| 전략 | 소요 시간 | 성공 / 거절 | 예외·재시도 | `issued_qty` vs `user_coupons` | 정합성 |
|---|---:|---|---|---|---|
| **v1** (락 없음) | 715 ms | 23 / 0 | 데드락 77건 (`1213`) | `14` vs `23` (9건 갱신 손실) | **실패** |
| **v2** (비관적 락) | 427 ms | 30 / 70 | 0건 | `30` vs `30` | **성공** |
| **v3** (낙관적 락) | 481 ms | 30 / 70 | 재시도 270회 | `30` vs `30` (`v=30`) | **성공** |
| **v4** (Redisson 락) | 1,171 ms | 30 / 70 | 0건 | `30` vs `30` (`v=30`) | **성공** |
| **v5** (Redis Lua) | 473 ms | 30 / 70 | 0건 | `30` vs `30` / Redis `30` | **성공** |

### B. 한정 수량 상품 주문 (초기 재고 30개 / 동시 요청 100명, 스레드풀 32)
| 전략 | 소요 시간 | 성공 / 거절 | 예외·재시도 | 남은 재고 vs `orders` | 정합성 |
|---|---:|---|---|---|---|
| **v1** (락 없음) | 119 ms | 17 / 0 | 데드락 83건 (`1213`) | `21` (9개 차감) vs `17` (8건 손실) | **실패** |
| **v2** (비관적 락) | 404 ms | 30 / 70 | 0건 | `0` vs `30` | **성공** |
| **v3** (낙관적 락) | 718 ms | 30 / 70 | 재시도 270회 | `0` vs `30` (`v=30`) | **성공** |
| **v4** (Redisson 락) | 1,321 ms | 30 / 70 | 0건 | `0` vs `30` (`v=30`) | **성공** |

### C. 중복·복합 경합 및 보상 롤백 검증
- **동일 유저 10회 동시 발급:** `v1`은 앱 체크(`exists`) 0건 차단 → DB `uk_user_coupon`(`1062`)이 9건 방어. `v2`~`v4`는 앱 레벨 9건 차단, `v5`는 Redis `SISMEMBER`로 DB 접근 0회 차단.
- **복합 경합 (`CompoundOrderConcurrencyTest`):** 동일 `userCoupon`을 서로 다른 상품 A·B 주문에 10회 동시 적용 시 `v2`~`v4` 모두 1건 성공·9건 차단·실패 트랜잭션 재고 원복(누수 0건) 확인.
- **`v5` 보상 롤백 (`V5RedisCompensationTest`):** Redis 당첨 후 DB 저장 실패 시 `SREM`으로 슬롯 복구, DB `UNIQUE(1062)` 위반 시에는 Redis Set을 유지해 직후 재요청부터 메모리에서 즉시 차단함을 검증.

---

## 6. 부하 테스트 및 병목 분석 (`perf` 프로필, SQL 로깅 비활성화)

### 실험 A. 선착순 쿠폰 폭주 처리량 비교 (`k6/exp1_coupon_rush.js`)
- **조건:** 100 VU / 총 2,000건 / 쿠폰 100매 (당첨률 5%, 탈락률 95%) / HikariCP `pool=10`
- **정합성:** 4전략 모두 `200 OK` 100건 + `409 Conflict` 1,900건, 실패율 **0.00%**

| 전략 | 총 소요 | TPS (`http_reqs`) | `avg` | `med` | `p(95)` | `max` |
|---|---:|---:|---:|---:|---:|---:|
| **v2** (비관적 락) | 5.4 s | 368.4 /s | 265.24 ms | 227.37 ms | 773.48 ms | 1.42 s |
| **v3** (낙관적 락) | 2.5 s | 803.0 /s | 122.43 ms | 24.05 ms | 828.93 ms | 2.03 s |
| **v4** (Redisson 락) | 20.5 s | 97.7 /s | 1,000 ms | 976.56 ms | 1.55 s | 2.98 s |
| **v5** (Redis Lua) | **1.0 s** | **1,928.3 /s** | **25.44 ms** | **1.04 ms** | **15.83 ms** | **1.01 s** |

- **`v2` vs `v3` 이중 패턴:** 소진 이후 95%(1,900건)의 거절 요청을 `v2`는 `FOR UPDATE`로 직렬화해 TPS가 밀렸고, `v3`는 읽기 락 없이 병렬 거절해 TPS는 2.2배 높았으나 초반 당첨 구간 재시도 폭증으로 `p95`(828.93 ms)·`max`(2.03 s) 꼬리 지연은 `v2`보다 악화됨.
- **`v5` 개선 효과:** 탈락자 95%의 DB 진입을 원천 차단해 `v4` 대비 TPS **19.7배**, `v2` 대비 **5.2배** 향상 (`p95`는 `v2` 대비 **98.0%**, `v4` 대비 **99.0%** 단축).

### 실험 B. 선착순 부하 중 일반 조회 API 커넥션 풀 격리 (`k6/exp2_pool_isolation.js`)
- **조건:** 선착순 쿠폰 80 VU + 무관한 주문 조회(`GET /api/v1/orders/{id}`) 5 VU, 15초 동시 실행 / 쿠폰 100매 / HikariCP `pool=10`

| 전략 | 조회 처리량 (15초) | 조회 `avg` | 조회 `med` | 조회 `p(95)` | 조회 `max` | 전체 TPS |
|---|---:|---:|---:|---:|---:|---:|
| **v2** (비관적 락) | 531건 (35.0/s) | 91.68 ms | 63.63 ms | 179.13 ms | 997.86 ms | 878.6 /s |
| **v3** (낙관적 락) | 1,039건 (68.7/s) | 21.97 ms | 19.02 ms | 34.56 ms | 141.81 ms | 3,882.3 /s |
| **v4** (Redisson 락) | **1,322건 (82.8/s)** | **6.34 ms** | 6.34 ms | **7.70 ms** | **10.15 ms** | 179.3 /s |
| **v5** (Redis Lua) | **1,256건 (83.1/s)** | 8.64 ms | **4.50 ms** | **11.23 ms** | 635.25 ms | **32,755.1 /s** |

- **`v2` 장애 전파 vs `v4`·`v5` 격리:** `v2`는 행 락 대기가 DB 커넥션을 점유해 무관한 주문 조회 API의 `p95`가 `179.13 ms`(`max 997.86 ms`)까지 악화됨. `v4`는 락 대기를 Redis로 격리해 `p95 7.70 ms`(**95.7% 단축**)로 보호했고, `v5`는 **32,755 TPS**를 처리하면서도 `p95 11.23 ms`(**93.7% 단축**)를 유지함.

### 실험 C. DB 실행 계획(`EXPLAIN`) 및 HikariCP 풀 증설(`10 → 30`) 비교
- **실행 계획(`EXPLAIN`) 검증:**
  - `v2` `SELECT ... FROM coupons WHERE id = ? FOR UPDATE`: `type=const`, `key=PRIMARY`, `rows=1` (갭 락 없이 단일 행 레코드 락 점유)
  - 중복 발급 체크 (`user_id`, `coupon_id`): `uk_user_coupon` 유니크 인덱스 기반 `const` 탐색 확인
  - `v5` 원자적 `UPDATE`: `type=range`, `key=PRIMARY`, `rows=1`, `Using where` (풀 스캔 없음)
- **HikariCP `pool=10` vs `pool=30` 비교:**
  - `v2` 커넥션 풀을 3배 늘려도 단일 행 X-Lock 병목으로 인해 `exp1` TPS는 `+27.0%`(`368.4 → 468.0/s`), `p95`는 `-2.1%`(`773.48 → 757.06 ms`) 개선에 그침.
  - `exp2` 일반 조회 `p95`도 `65.27 ms`(`max 609.78 ms`)로 완화됐으나, `pool=10` 기준 `v4`(`7.70 ms`) 대비 **8.5배**, `v5`(`11.23 ms`) 대비 **5.8배** 느림. 커넥션 풀 증설보다 앞단(Redis) 차단·격리가 근본 해법임을 확인.

---

## 7. 핵심 트러블슈팅 및 회고

1. **락 미적용(`v1`) 상태에서 MySQL Deadlock(`ErrorCode: 1213`) 대량 발생**
   - **원인:** `UserCoupon`·`Order`의 `IDENTITY` 전략 즉시 `INSERT`가 FK 참조 무결성 검증을 위해 부모 행에 공유 락(S-Lock)을 잡은 뒤, 커밋 시점 `UPDATE`가 배타 락(X-Lock)으로 승격하려다 다수 트랜잭션이 교착 상태에 빠짐.
   - **해결:** `v2`는 부모 행 X-Lock 선획득(`FOR UPDATE`), `v3`는 자식 `INSERT` 전 부모 `flush()` 선실행, `v5`는 부모 원자적 `UPDATE` 선실행으로 데드락을 0건으로 제거.
2. **InnoDB `REPEATABLE_READ` 스냅샷 생성 시점과 중복 체크 순서**
   - **원인:** `v2`에서 `exists`를 `FOR UPDATE`보다 먼저 실행하면 첫 일반 `SELECT` 시점에 MVCC 스냅샷이 고정되어 선행 커밋 이력을 보지 못할 수 있음.
   - **해결:** X-Lock 획득 이후에 `exists`를 실행해 직렬화 이후 시점의 최신 커밋 데이터를 읽도록 배치, DB `UNIQUE(1062)` 예외 없이 앱 레벨에서 중복 차단.
3. **낙관적 락(`v3`) 고경합 충돌 폭증과 커넥션 풀 크기의 상관관계**
   - **관찰:** HikariCP 풀 크기(`10`)만큼 동시 진입한 트랜잭션이 매 갱신마다 1건 성공·9건 충돌해 30건 갱신에 정확히 **270회(`30 × 9`)** 재시도 발생. 재시도 루프(Facade)를 `@Transactional` Worker 바깥으로 분리해 새 영속성 컨텍스트에서 최신 `version`을 읽도록 구현.
4. **분산 락(`v4`) 해제 시점과 테스트 격리**
   - **해결:** Redisson 락을 `@Transactional(REQUIRES_NEW)` 바깥에 배치해 `@Version` 활성화 상태에서도 충돌 0건으로 `커밋 → 언락` 순서를 검증. 통합 테스트의 스레드풀 기아 데드락(`CountDownLatch` > 풀 크기)과 잔여 데이터 의존성(`count()` → `countByProductId()`)을 수정해 21개 전체 회귀 테스트 안정화.

---

## 8. 로컬 실행 및 재현 방법

```bash
# 1. 저장소 클론
git clone [https://github.com/KoEunsuk/flash-deal-api.git](https://github.com/KoEunsuk/flash-deal-api.git)
cd flash-deal-api

# 2. MySQL(3307), Redis(6380) 컨테이너 기동
docker compose up -d

# 3. 전체 정합성·복합경합·보상롤백 통합 테스트 실행 (21 tests)
./gradlew test

# 4. k6 부하 테스트 실행 (perf 프로필로 서버 기동 후 별도 터미널에서 실행)
./gradlew bootRun --args='--spring.profiles.active=perf'
k6 run -e STRATEGY=v5 k6/exp1_coupon_rush.js
k6 run -e STRATEGY=v5 k6/exp2_pool_isolation.js

# 5. 종료
docker compose stop
```

---

## 9. 한계 및 확장 방안

- **로컬 단일 머신 계측의 한계:** 앱·MySQL·Redis·k6가 단일 PC 리소스를 공유하므로 절대 TPS 자체보다 동일 조건에서의 전략 간 상대 배율과 지연 패턴에 의미가 있음.
- **초대규모 당첨 쓰기 확장:** 현재 `v5`는 당첨자만 동기 DB `UPDATE`를 수행하므로 당첨 수량 자체가 수만~수십만 매인 경우 DB 쓰기가 병목이 될 수 있음. 이 경우 Redis Lua로 선착순 판별·즉시 응답 후 Kafka 또는 Redis Streams 컨슈머를 통한 비동기 배치 적재(Outbox/DLQ 포함)로 확장 가능.