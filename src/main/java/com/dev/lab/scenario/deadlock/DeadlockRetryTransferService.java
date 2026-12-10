package com.dev.lab.scenario.deadlock;

import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;

import java.util.concurrent.ThreadLocalRandom;

/**
 * lab-notes/ScenarioBasedLearning/04_DB_Deadlock_Lock_Ordering.md 3장 방안 B (데드락
 * 발생 시 재시도).
 * 락 순서를 통일할 수 없는 경우(예: 다른 순서로 row를 건드리는 배치)를 가정해, 일부러 락 순서가 뒤죽박죽인
 * NoOrderingTransferService를 감싼다. 데드락은 여전히 발생하지만, DB가 희생시킨 트랜잭션을 처음부터 다시 실행해
 * 호출자 입장에서는 결국 성공하게 만드는 사후 방어책이다.
 *
 * (작업 순서 4/4 — package-info.java 참고) TODO: 아래 순서대로 구현하세요.
 * 1) 루프 안에서 noOrderingTransferService.transfer()를 호출하고, 성공하면 "몇 번째 시도에서 성공했는지"를
 * 반환한다.
 * (테스트는 이 값으로 "데드락이 실제로 났고(>1), 상한 안에서 복구됐는지(<= MAX_ATTEMPTS)"를 검증한다)
 * 2) 데드락 예외만 잡는다. 어떤 타입인지는 2번 작업 후 테스트 콘솔의 "예외 타입:" 출력을 보고,
 * 그 클래스의 상위 계층 중 "락 획득 실패"를 의미하는 Spring 예외를 골라 잡으세요.
 * Exception/RuntimeException 전체를 잡으면 안 됩니다 — 잔액 부족(IllegalStateException)처럼
 * 다시 해도 똑같이 실패할 비즈니스 예외까지 재시도하게 됩니다.
 * 3) 잡았다면 잠깐 기다린 뒤 다시 시도한다. 시도 횟수가 MAX_ATTEMPTS에 도달하면 잡은 예외를 그대로 다시 던진다.
 * 4) 대기 시간 설계가 이 실습의 핵심이다.
 * - 대기 없이 즉시 재시도하면, 방금 서로 데드락을 낸 트랜잭션들이 같은 박자로 다시 부딪혀 상한을 다 써버린다
 * (스캐폴딩 검증 때 실측: 대기 없음 → 5번 중 5번 실패).
 * - 고정 대기도 같은 문제를 갖는다. 시도할수록 대기 상한이 늘어나는 방식(exponential backoff)에
 * 무작위성(jitter)을 섞어서 재시도 시점이 서로 어긋나게 만드세요. 상한에는 최대값(cap)도 두세요.
 * - 여기서 Thread.sleep을 쓰는 건 CLAUDE.md가 금지하는 "테스트에서 타이밍 흉내내기"가 아니라 실제 백오프 정책이다.
 * InterruptedException을 받으면 인터럽트 플래그를 복구하고 더 재시도하지 마세요.
 *
 * 왜 이 클래스에는 @Transactional을 붙이지 않고, 트랜잭션 메서드를 "다른 빈"에서 호출하는가?
 * - DB는 데드락 희생자의 트랜잭션 전체를 이미 롤백했다. 재시도는 "같은 트랜잭션 안에서 다시 시도"가 아니라
 * "새 트랜잭션을 처음부터 다시 시작"이어야 한다. 이 메서드가 트랜잭션 안에 있다면 무슨 일이 생길지 생각해 보세요.
 * - 같은 클래스 안의 @Transactional 메서드를 this로 호출하면 프록시를 거치지 않는다(self-invocation).
 * 그래서 재시도 루프(바깥)와 트랜잭션 경계(안쪽)를 서로 다른 빈으로 나눈다.
 */
@Service
public class DeadlockRetryTransferService {

    // 테스트 스펙의 일부 — 테스트가 이 값을 상한으로 검증한다.
    public static final int MAX_ATTEMPTS = 10;

    static final long BASE_DELAY_MS = 10L;
    static final long MAX_DELAY_MS = 200L;

    private final NoOrderingTransferService noOrderingTransferService;

    public DeadlockRetryTransferService(NoOrderingTransferService noOrderingTransferService) {
        this.noOrderingTransferService = noOrderingTransferService;
    }

    public int transfer(Long fromAccountId, Long toAccountId, long amount) {
        int attempts = 1;
        while (true) {
            try {
                noOrderingTransferService.transfer(fromAccountId, toAccountId, amount);
                return attempts;
            } catch (PessimisticLockingFailureException e) {
                if (attempts == MAX_ATTEMPTS) {
                    throw e;
                }

                attempts++;

                // 재시도 1번째(attempts == 2)는 BASE, 이후 2배씩 늘리고 MAX에서 멈춘다 (10 → 20 → 40 → 80 → 160 → 200 ...).
                long upperBound = Math.min(BASE_DELAY_MS << (attempts - 2), MAX_DELAY_MS);
                // full jitter: 1 ~ upperBound 사이에서 무작위로 골라, 같이 데드락을 낸 트랜잭션들이 같은 순간에 깨어나지 않게 한다.
                // nextLong의 끝값은 포함되지 않으므로 +1. (끝값이 시작값 이하이면 IllegalArgumentException)
                long sleepMillis = ThreadLocalRandom.current().nextLong(1, upperBound + 1);
                try {
                    Thread.sleep(sleepMillis);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
            }
        }
        // while (true)는 return/throw로만 빠져나가므로 컴파일러가 루프 뒤를 "도달 불가"로 판단한다.
        // 그래서 여기에 throw 문을 실제로 두면 "unreachable statement" 컴파일 에러가 난다.
        //
        // [대안] 조건이 있는 루프로 쓰면, 컴파일러는 조건이 false가 되어 루프를 빠져나올 수 있다고 보고
        // 루프 뒤에 return 또는 throw를 요구한다. 거기에 숫자를 return하면 실패를 성공처럼 돌려주는
        // 거짓 성공 경로가 생기므로, "여기 오면 코드 버그"라는 뜻으로 IllegalStateException을 던진다.
        //
        // for (int attempts = 1; attempts <= MAX_ATTEMPTS; attempts++) {
        //     try {
        //         noOrderingTransferService.transfer(fromAccountId, toAccountId, amount);
        //         return attempts;
        //     } catch (PessimisticLockingFailureException e) {
        //         if (attempts == MAX_ATTEMPTS) {
        //             throw e;
        //         }
        //         // ... 백오프 대기 ...
        //     }
        // }
        // throw new IllegalStateException("도달 불가: 재시도 루프는 return 또는 throw로만 끝나야 한다");
    }
}
