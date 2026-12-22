package com.dev.lab.scenario.replicalag;

import javax.sql.DataSource;

import java.util.HashMap;
import java.util.Map;

import org.springframework.jdbc.datasource.LazyConnectionDataSourceProxy;
import org.springframework.jdbc.datasource.lookup.AbstractRoutingDataSource;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Read/Write Splitting의 핵심 — 커넥션을 달라는 요청이 올 때마다 Master/Replica 중 하나를 고른다.
 * 문서 1장 구조의 "readOnly=true → Replica"가 바로 이 클래스가 하는 일이다.
 *
 * (작업 순서 2/7 — package-info.java 참고)
 */
public class ReplicationRoutingDataSource extends AbstractRoutingDataSource {

  /**
   * 2-1. TODO: 아래 우선순위대로 DataSourceType을 돌려준다.
   * 1) ReplicationRoutingContext에 Master 강제 신호가 켜져 있으면 무조건 MASTER.
   * (Read-Your-Writes 방안이 readOnly 트랜잭션 안에서도 Master를 보게 만드는 통로)
   * 2) 그렇지 않으면 "지금 스레드에 묶인 트랜잭션이 읽기 전용인가?"로 결정한다.
   * 
   * @Transactional(readOnly = true)가 그 정보를 어디에 기록해두는지 찾아본다 —
   *                         org.springframework.transaction.support 패키지에 현재 트랜잭션
   *                         상태를 static 메서드로 노출하는 클래스가 있다.
   *                         읽기 전용이면 REPLICA, 아니면(쓰기 트랜잭션, 트랜잭션 밖) MASTER.
   */
  @Override
  protected Object determineCurrentLookupKey() {
    boolean isMasterOn = ReplicationRoutingContext.isMasterForced();

    if (isMasterOn) {
      return DataSourceType.MASTER;
    }
    boolean isReadOnly = TransactionSynchronizationManager.isCurrentTransactionReadOnly();
    if (isReadOnly) {
      return DataSourceType.REPLICA;
    }
    return DataSourceType.MASTER;
  }

  /**
   * 2-2. TODO: 테스트 설정이 이 메서드로 애플리케이션용 DataSource를 만든다. 아래 순서로 조립한다.
   * 1) ReplicationRoutingDataSource를 만들고, DataSourceType → 실제 DataSource 맵을
   * target으로 등록한다.
   * 2) 기본 target도 지정한다. 판단이 애매할 때(트랜잭션 밖 등) 어느 쪽이 "안전한" 기본값일까?
   * 3) 이 객체는 Spring 빈으로 등록되지 않고 여기서 직접 new 된다. 그러면 InitializingBean 콜백이 자동으로 불리지
   * 않는다 —
   * target 맵을 실제로 해석(resolve)하는 메서드를 직접 호출해야 한다.
   * 4) 그대로 반환하지 말고, spring-jdbc의 "실제 커넥션 획득을 첫 SQL 실행 시점까지 미루는" DataSource 프록시로 한
   * 번 더 감싸서 반환한다.
   * 왜 필요한가? 감싸지 않은 채로 테스트 "쓰기_트랜잭션은_Master로_읽기_전용_트랜잭션은_Replica로_라우팅된다"를 돌려보고,
   * AbstractPlatformTransactionManager.startTransaction()에서 doBegin()(커넥션 획득)과
   * prepareSynchronization()(readOnly 플래그 기록)이 어떤 순서로 호출되는지 확인해본다.
   * (덤: 이 지연 덕분에 TimeBased/Gtid 서비스가 readOnly 트랜잭션 "안에서" 첫 쿼리 전에 강제 신호를 켜도 먹힌다)
   */
  public static DataSource createLazyRoutingDataSource(DataSource master, DataSource replica) {
    ReplicationRoutingDataSource routingDataSource = new ReplicationRoutingDataSource();

    // 키는 determineCurrentLookupKey()가 반환하는 값과 "같은 객체"여야 한다 — 문자열 "MASTER"를 키로 넣으면
    // enum DataSourceType.MASTER로는 찾을 수 없어 기본값으로 빠지거나 예외가 난다.
    // 변수 타입을 Map<Object, Object>로 못박는 이유: setTargetDataSources()의 파라미터 타입이 그렇기 때문
    // (Map<DataSourceType, DataSource>는 제네릭 불변성 때문에 Map<Object, Object>로 넘길 수 없다).
    Map<Object, Object> targetDataSources = new HashMap<>();
    targetDataSources.put(DataSourceType.MASTER, master);
    targetDataSources.put(DataSourceType.REPLICA, replica);
    routingDataSource.setTargetDataSources(targetDataSources);

    // 키를 못 찾았을 때의 안전망. Replica로 잘못 가면 쓰기 실패/오래된 데이터지만, Master로 잘못 가면 부하만 조금 늘 뿐이다.
    routingDataSource.setDefaultTargetDataSource(master);

    // 위 두 setter는 원본을 "등록"만 한다. 실제 조회용 맵(resolvedDataSources)은 이 호출이 채운다.
    // 직접 new 한 객체라 Spring이 InitializingBean 콜백을 대신 불러주지 않으므로 수동 호출이 필요하다.
    routingDataSource.afterPropertiesSet();

    // 트랜잭션 매니저는 readOnly 플래그를 기록하기 "전에" 커넥션부터 얻는다(doBegin →
    // prepareSynchronization).
    // 프록시로 감싸 실제 커넥션 획득(= 라우팅 판단)을 첫 SQL 시점까지 미뤄야 readOnly 트랜잭션이 Replica로 간다.
    // 이 프록시는 생성자에서 스스로 afterPropertiesSet()을 호출하므로 따로 부를 필요가 없다.
    return new LazyConnectionDataSourceProxy(routingDataSource);
  }
}
