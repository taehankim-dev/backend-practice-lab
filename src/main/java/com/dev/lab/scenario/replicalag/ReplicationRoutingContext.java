package com.dev.lab.scenario.replicalag;

/**
 * "이번 읽기는 readOnly여도 Master로 보내라"는 강제 신호를 현재 스레드에 들고 있는 홀더.
 * Read-Your-Writes 방안(①, ②)과 row 개수 비교 접근이 모두 이 신호 하나로 라우팅을 뒤집는다.
 *
 * (작업 순서 1/7 — package-info.java 참고) TODO:
 * 1) 요청(=스레드)마다 독립된 값이 필요하다. 여러 사용자의 요청이 동시에 들어와도 서로의 신호가 섞이면 안 된다.
 * JDK에 이미 있는 "스레드별 저장소" 클래스를 static 필드로 하나 둔다.
 * 2) forceMaster(): 신호를 켠다.
 * 3) isMasterForced(): 신호가 켜져 있는지 돌려준다. 한 번도 켠 적이 없는 스레드에서도 NPE 없이 false여야 한다.
 * 4) clear(): 신호를 정리한다. "false로 덮어쓰기"와 "값 자체를 제거하기" 중 무엇이 맞을까?
 * 생각해볼 것: 톰캣/ExecutorService는 스레드를 재사용한다. 정리를 빼먹으면 다음 요청(다른 사용자)은 어디로 갈까?
 * (테스트 "Master_강제_라우팅_컨텍스트는_읽기가_끝나면_정리되어야_한다"가 정리 누락을 잡아낸다)
 */
public final class ReplicationRoutingContext {

  private static final ThreadLocal<Boolean> MASTER_FORCED = ThreadLocal.withInitial(() -> false);

  private ReplicationRoutingContext() {

  }

  public static void forceMaster() {
    MASTER_FORCED.set(true);
  }

  public static boolean isMasterForced() {
    return MASTER_FORCED.get();
  }

  public static void clear() {
    MASTER_FORCED.remove();
  }
}
