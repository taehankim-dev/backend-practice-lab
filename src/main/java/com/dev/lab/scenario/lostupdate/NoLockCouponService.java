package com.dev.lab.scenario.lostupdate;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * lab-notes/ScenarioBasedLearning/01_Lost_Update_Connection_Pool_Exhaustion.md의
 * issueCoupon()을
 * 그대로 재현하는 미적용 버전. 두 스레드가 같은 remaining 값을 커밋 전에 동시에 읽으면
 * 둘 다 "발급 가능"으로 판단해 재고보다 많은 쿠폰이 발급되는 Lost Update를 직접 재현해보세요.
 *
 * (작업 순서 1/3 — package-info.java 참고) TODO: 아래 순서 그대로 구현하세요. (문서의 issueCoupon()과
 * 동일한 3단계입니다)
 * 1) couponStockRepository.findById(stockId)로 CouponStock을 조회한다. 없으면 예외를 던진다.
 * 2) 조회한 stock에 재고가 남아있는지 판단한다 (CouponStock.hasRemaining() 사용).
 * 3) 남아있으면 stock.decrease()로 감소시키고 true를, 없으면 false를 반환한다.
 * 주의: 이 3단계 사이에 락을 걸거나 재조회를 추가하면 안 됩니다 — 문제를 "재현"하는 게 목적입니다.
 */
@Service
public class NoLockCouponService {

    private final CouponStockRepository couponStockRepository;

    public NoLockCouponService(CouponStockRepository couponStockRepository) {
        this.couponStockRepository = couponStockRepository;
    }

    @Transactional
    public boolean issue(Long stockId) {
        CouponStock stock = couponStockRepository.findById(stockId).orElseThrow();

        // !stock.hasRemaining과 동치.
        if (stock.getRemaining() <= 0) {
            return false;
        }
        stock.decrease();
        return true;
    }
}
