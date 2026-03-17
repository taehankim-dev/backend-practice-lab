package com.dev.lab.project.domain;

import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.test.context.ActiveProfiles;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE) // 실제 RDS(MySQL) 사용
@ActiveProfiles("local")
class ProjectRepositoryTest {

}
