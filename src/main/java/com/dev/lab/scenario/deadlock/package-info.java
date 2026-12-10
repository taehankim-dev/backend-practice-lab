/**
 * lab-notes/ScenarioBasedLearning/04_DB_Deadlock_Lock_Ordering.md 재현.
 * 비관적 락(SELECT ... FOR UPDATE)으로 Lost Update는 막았지만, 반대 방향 이체(A→B, B→A)가 겹치면
 * 락 획득 순서가 엇갈려 순환 대기(Circular Wait) → 데드락이 나는 문제를 재현하고,
 * 문서의 방안 A(Lock Ordering)와 방안 B(데드락 감지 후 재시도)를 각각 구현해 증명한다.
 *
 * Account 엔티티(withdraw/deposit)는 미리 제공되어 있다. 이 시나리오의 초점은 도메인 로직이 아니라 락 획득 순서다.
 *
 * 작업 순서 (이 순서대로 진행하세요):
 *   1. AccountRepository — 계좌 한 건을 비관적 쓰기 락(SELECT ... FOR UPDATE)으로 조회하는 메서드를 추가한다.
 *      나머지 세 서비스가 모두 이 메서드 하나로 락을 건다.
 *   2. NoOrderingTransferService.transfer() — 문서 1장 코드 그대로, 파라미터 순서(from → to)대로 잠그는 미적용 버전.
 *      → 여기까지 하고 테스트를 돌려 1번 테스트가 GREEN인지, 콘솔에 찍힌 예외 타입이 무엇인지 확인한다
 *        (4번에서 어떤 예외를 잡아야 하는지가 여기서 결정된다).
 *   3. LockOrderingTransferService.transfer() — 방안 A. 항상 작은 ID부터 잠그고, 잠근 뒤에 from/to를 되찾아 이체한다.
 *   4. DeadlockRetryTransferService.transfer() — 방안 B. 데드락으로 롤백된 트랜잭션을 백오프 후 처음부터 재실행한다.
 *   5. ./gradlew test --tests "com.dev.lab.scenario.deadlock.*" 로 세 테스트가 모두 GREEN인지 확인한다.
 *      (데드락은 타이밍에 따라 나므로 --rerun으로 몇 번 반복해 흔들리지 않는지까지 확인한다)
 */
package com.dev.lab.scenario.deadlock;
