/**
 * lab-notes/ScenarioBasedLearning/01_Lost_Update_Connection_Pool_Exhaustion.md 재현.
 * "선착순 쿠폰 발급"에서 조회-판단-차감이 원자적이지 않아 재고보다 많은 쿠폰이 발급되는
 * Lost Update를, 문서의 해결책 A(원자적 조건부 UPDATE)로 해결하는 과정을 코드로 증명한다.
 *
 * 작업 순서 (이 순서대로 진행하세요):
 *   1. NoLockCouponService.issue() — 문제를 재현하는 미적용 버전부터 작성한다.
 *      새 API가 필요 없고, CouponStock에 이미 있는 hasRemaining()/decrease()만 조합하면 된다.
 *   2. CouponStockRepository — "재고가 남아있을 때만 원자적으로 감소"시키는 메서드를 추가한다.
 *   3. AtomicUpdateCouponService.issue() — 2번에서 만든 메서드를 호출하도록 마무리한다.
 *   4. ./gradlew test --tests "com.dev.lab.scenario.lostupdate.*" 로 두 테스트가 모두 GREEN인지 확인한다.
 */
package com.dev.lab.scenario.lostupdate;
