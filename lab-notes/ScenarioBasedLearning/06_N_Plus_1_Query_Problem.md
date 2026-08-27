# Update 26.08.27

---
# 게시글 목록 조회 API의 트래픽 증가 시 응답 지연 (N+1 쿼리 문제)

## 1. 개요 및 문제 상황
- **시스템 구조**:
  ```
  Client → Spring Boot App (JPA/Hibernate) → MySQL
  ```
  ```java
  @Entity
  public class Post {
      @Id @GeneratedValue
      private Long id;
      private String title;

      @ManyToOne(fetch = FetchType.LAZY)
      private Member author;
  }

  public List<PostResponse> getPosts() {
      List<Post> posts = postRepository.findAll(); // 쿼리 ①: SELECT * FROM post
      return posts.stream()
              .map(post -> new PostResponse(post.getTitle(), post.getAuthor().getName()))
              .toList();
  }
  ```
- **발생 문제**: 게시글 20개를 조회하는 API 요청 하나에서 DB 쿼리가 21번 발생. 게시글 수에 정비례해서 쿼리 횟수가 늘어나 트래픽/데이터가 늘수록 응답 시간이 급격히 느려짐.

## 2. 레이어별 원인 분석 및 CS 개념
- **문제 발생 레이어**: App (JPA/Hibernate의 연관관계 로딩 전략)
- **관련 핵심 CS 원리**:
  - **지연 초기화(Lazy Initialization)와 프록시(Proxy)**: `FetchType.LAZY`로 설정하면, 목록 조회 시 각 Post의 `author`는 진짜 Member 객체가 아니라 **ID값만 채워진 프록시(가짜 껍데기 객체)**로 채워짐. `post.getAuthor()`는 이 프록시를 반환할 뿐 DB에 가지 않지만, `.getName()`처럼 실제 필드 값에 접근하는 순간 그제서야 `SELECT ... FROM member WHERE id = ?` 쿼리가 발생함.
  - **N+1**: 목록 조회 1번 + 루프를 돌며 처음 접근하는 프록시 개수만큼(최악의 경우 게시글 수만큼) 추가 쿼리가 발생 — "게시글 20개 → 21번 쿼리"가 정확히 이 패턴.

## 3. 해결 방안 및 Trade-off

### 방안 A: Fetch Join (`@ManyToOne`/`@OneToOne`에 한해 안전)
- **동작 방식**: `SELECT p FROM Post p JOIN FETCH p.author`처럼 연관 엔티티를 한 번의 JOIN 쿼리로 함께 가져옴.
- **장점**: 쿼리 1번으로 N+1 완전 제거. `@ManyToOne`/`@OneToOne`(1:1 매칭)에서는 row가 늘어나지 않아 페이징(`LIMIT`/`OFFSET`)과 함께 써도 안전함.
- **단점/한계**: `@OneToMany`/`@ManyToMany` 같은 **컬렉션**을 Fetch Join하면 안전하지 않음 (4장 참고).

### 방안 B: `@BatchSize` (또는 `hibernate.default_batch_fetch_size`)
- **동작 방식**: 프록시를 하나씩 초기화하는 대신, 최근 접근한 프록시들의 ID를 모아 `IN (id1, id2, ...)`으로 한 번에 조회.
- **장점**: 원본 쿼리(페이징 포함)를 건드리지 않아 컬렉션이 얽힌 복잡한 케이스에서도 안전하게 N+1을 완화.
- **단점/한계**: 완전히 1번의 쿼리로 줄이는 게 아니라 "N번 → N/batchSize번"으로 줄이는 것이라 Fetch Join보다는 쿼리 수가 많음.

## 4. 심화: 컬렉션(1:N) Fetch Join과 페이징의 충돌

**추가 조건**: 게시글 목록에 작성자 이름뿐 아니라 댓글 목록(`post.comments`, `@OneToMany`)까지 함께 보여줘야 한다면?

- **결론**: 이 경우 Fetch Join은 더 이상 안전하지 않음.
- **이유**: Post 1개가 댓글 3개를 가지면, `JOIN FETCH p.comments` 결과는 다음처럼 Post 데이터가 댓글 수만큼 중복되어 나옴(Cartesian Product):
  ```
  post_id | title  | comment_id
  --------|--------|----------
  1       | "글1"  | 101
  1       | "글1"  | 102
  1       | "글1"  | 103
  2       | "글2"  | 201
  ```
  Post는 2개인데 row는 4개. 이 상태에서 DB에 `LIMIT 10`을 걸면 "게시글 10개"가 아니라 "조인된 row 10개"만 잘려나가, 특정 게시글의 댓글이 중간에 잘리는 등 원래 의도가 깨짐.
- **Hibernate의 우회 동작**: 이를 감지하면 DB에 `LIMIT`을 아예 보내지 않고 전체 결과를 메모리로 가져온 뒤 애플리케이션에서 잘라냄 → 페이징으로 DB 부하를 줄이려던 목적 자체가 무의미해짐(데이터가 많으면 전체를 메모리에 올려야 함).
- **해결**: 이런 경우엔 방안 B(`@BatchSize`)를 사용 — 게시글 목록은 원본 페이징 쿼리 그대로 가져오고, 댓글은 프록시 초기화 시점에 배치로 조회.

## 5. 참고: 팬아웃(Fan-out)은 N+1과 다른 문제다

**질문**: 4장의 Cartesian Product 예시가 "1:N 관계에 잘못된 컬럼으로 `LEFT`/`RIGHT JOIN`을 걸었을 때" 생기는 row 중복 현상과 비슷해 보이는데, 이것도 N+1 문제인가?

- **같은 근본 원리**: 맞다. `JOIN FETCH p.comments`든, 순수 SQL에서 매칭 대상이 유일하지 않은 컬럼(1:N 관계의 "N" 쪽, 혹은 실수로 잘못된 컬럼)으로 JOIN을 걸든 원리는 동일하다 — JOIN은 왼쪽 테이블의 한 row에 오른쪽 테이블에서 매칭되는 row가 몇 개 있는지만큼 그 왼쪽 row를 복제해 결과에 뿌린다(관계형 대수의 기본 동작). 이 현상을 **팬아웃(Fan-out)**이라 부르며, ORM 특유의 문제가 아니라 SQL JOIN 자체의 성질이다.
- **N+1과는 반대 방향의 실패 양상**:

  | | N+1 | 팬아웃(Cartesian Product) |
  |---|---|---|
  | **쿼리 개수** | 너무 많음 (1+N번) | 딱 1번 |
  | **원인** | 연관 데이터를 안 묶고 각자 따로 조회 | 1:N 관계를 JOIN으로 묶다가 row가 중복됨 |
  | **증상** | DB 왕복 횟수 폭발 | 결과 집합(row 수) 자체가 부풀어 오름 |

  Fetch Join은 원래 N+1의 해결책이지만, 그 대상이 컬렉션(1:N)이면 오히려 반대쪽 문제인 팬아웃을 만들어낸다 — "쿼리를 한 번으로 줄이려다 그 한 번의 결과가 부풀어 오르는" 트레이드오프로, 같은 원인(1:N 연관관계)에서 나온 두 개의 서로 다른 얼굴이다.

## 6. 기술 면접 대비 요약 (Key Takeaway)
- **Q. JPA에서 N+1 문제는 왜 발생하고 어떻게 해결하나요?**
- **A.** `FetchType.LAZY` 연관관계는 실제 엔티티 대신 ID만 가진 프록시로 채워지고, 그 필드에 처음 접근하는 순간 개별 쿼리가 발생한다. 목록을 순회하며 이 접근이 반복되면 최악의 경우 목록 크기만큼(N) 추가 쿼리가 발생해 "조회 1번 + N번" 구조가 된다. 해결책은 Fetch Join으로 연관 엔티티를 한 번의 JOIN으로 가져오거나, `@BatchSize`로 프록시들을 묶어서 배치 조회하는 것이다. 다만 Fetch Join은 `@ManyToOne`/`@OneToOne`처럼 row가 늘어나지 않는 관계에서만 페이징과 안전하게 병행되며, `@OneToMany` 같은 컬렉션을 Fetch Join하면 Cartesian Product로 row가 뻥튀기되어 DB 레벨 페이징이 깨지고 Hibernate가 메모리 페이징으로 우회하게 된다. 컬렉션이 얽힌 경우엔 `@BatchSize`가 더 안전한 선택이다.
---
