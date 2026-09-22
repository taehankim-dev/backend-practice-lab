package com.dev.lab.scenario.lostupdate;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * lab-notes/ScenarioBasedLearning/01_Lost_Update_Connection_Pool_Exhaustion.md
 * 3장 방안 A
 * (원자적 조건부 UPDATE)를 구현해, NoLockCouponService에서 재현한 Lost Update를 해결해보세요.
 *
 * (작업 순서 3/3 — package-info.java 참고) TODO:
 * 1) CouponStockRepository에 "재고가 남아있을 때만 원자적으로 감소시키는" 메서드를 먼저 추가하세요
 * (CouponStockRepository.java의 TODO 힌트 참고).
 * 2) 그 메서드를 호출하고, 반환값(영향받은 row 수)이 0보다 큰지로 성공 여부를 판단해 반환하세요.
 * 완성되면 SELECT로 재고를 미리 조회하는 코드가 이 클래스 어디에도 없어야 합니다.
 */
@Service
public class AtomicUpdateCouponService {

    private final CouponStockRepository couponStockRepository;

    public AtomicUpdateCouponService(CouponStockRepository couponStockRepository) {
        this.couponStockRepository = couponStockRepository;
    }

    @Transactional
    public boolean issue(Long stockId) {
        // throw new UnsupportedOperationException("TODO: 원자적 조건부 UPDATE 메서드를 호출하도록
        // 구현하세요.");
        int updatedRow = couponStockRepository.decreaseStock(stockId);
        return updatedRow > 0;
    }
}
