package com.roost.repository;

import com.roost.model.Role;
import com.roost.model.User;
import com.roost.testsupport.SharedPostgres;
import com.roost.util.EmailNormalizer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.containers.PostgreSQLContainer;

import static org.junit.jupiter.api.Assertions.assertEquals;

@DataJpaTest(properties = "spring.sql.init.mode=never")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class UserDeviceTokenRepositoryTest {

    @ServiceConnection
    static PostgreSQLContainer<?> postgres = SharedPostgres.container();

    @Autowired
    private UserDeviceTokenRepository devices;

    @Autowired
    private TestEntityManager em;

    private Long persistUser(String prefix) {
        User user = new User();
        user.setName(prefix);
        user.setEmail(EmailNormalizer.normalize(prefix + "+" + System.nanoTime() + "@example.com"));
        user.setPassword("hashed-password");
        user.setRole(Role.TENANT);
        return em.persist(user).getId();
    }

    @Test
    void anAccountKeepsSeveralDevicesAndADeviceHasOneAccount() {
        Long first = persistUser("first");
        Long second = persistUser("second");
        String phone = "phone-" + System.nanoTime();
        String tablet = "tablet-" + System.nanoTime();
        devices.register(first, phone);
        devices.register(first, tablet);

        devices.register(second, phone);
        em.clear();

        assertEquals(1, devices.findByUserId(first).size());
        assertEquals(1, devices.findByUserId(second).size());
    }
}
