package com.dev.lab.scenario.lostupdate;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface CouponStockRepository extends JpaRepository<CouponStock, Long> {

    // (작업 순서 2/3 — package-info.java 참고)
    // TODO: "재고가 남아있을 때만" 원자적으로 감소시키는 메서드를 여기에 추가하세요.
    //
    // 힌트 1) SELECT로 조회 -> 애플리케이션에서 remaining > 0 판단 -> UPDATE 로 저장, 이
    // 순서로는
    // 조회와 갱신 사이에 시간차가 생겨 NoLockCouponService와 똑같은 문제가 재현된다.
    // 조건(remaining > 0)을 UPDATE 문의 WHERE 절 자체에 걸어야 그 시간차가 사라진다
    // (lab-notes/ScenarioBasedLearning/01_Lost_Update_Connection_Pool_Exhaustion.md
    // 3장 방안 A 참고).
    // 힌트 2) Spring Data JPA에서 SELECT가 아닌 UPDATE 쿼리를 직접 실행하려면 @Query 하나만으로는
    // 부족합니다. 어떤 애노테이션을 더 붙여야 하는지 찾아보세요.
    // 힌트 3) 메서드의 반환 타입을 int로 두고 "영향받은 row 수"를 반환하게 만들면,
    // 그 값이 0인지 1인지만으로 발급 성공 여부를 판단할 수 있습니다.
    // 메서드 이름은 자유롭게 정하되, AtomicUpdateCouponService에서 그대로 호출하게 되니 이름을 맞추세요.

    // 현재 테스트에선 문제가 안되지만(각 스레드가 매번 새 트랜잭션이라 영속성 컨텍스트를 안 씀),
    // 같은 트랜잭션 안에서 Bulk UPDATE 이후 같은 엔티티를 다시 조회하면 영속성 컨텍스트에 캐시된 stale 값을 돌려줄 수 있다.
    // 그래서 Bulk UPDATE 쿼리엔 습관적으로 붙여두면 좋다.
    @Modifying(clearAutomatically = true)
    @Query("update CouponStock c set c.remaining = remaining - 1 WHERE remaining > 0 AND c.id = :stockId")
    int decreaseStock(Long stockId);
}
