package com.roost.repository;

import com.roost.model.Role;
import com.roost.model.User;
import com.roost.model.UserNotification;
import com.roost.testsupport.SharedPostgres;
import com.roost.util.EmailNormalizer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.containers.PostgreSQLContainer;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DataJpaTest(properties = "spring.sql.init.mode=never")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class UserNotificationRepositoryTest {

    @ServiceConnection
    static PostgreSQLContainer<?> postgres = SharedPostgres.container();

    @Autowired
    private UserNotificationRepository notifications;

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

    private UserNotification save(Long userId) {
        UserNotification entry = new UserNotification();
        entry.setUserId(userId);
        entry.setType("system");
        entry.setTitle("Title");
        entry.setBody("Body");
        entry.setCreatedAt(Instant.now());
        return notifications.saveAndFlush(entry);
    }

    @Test
    void anEntryIsVisibleOnlyToItsOwner() {
        Long owner = persistUser("owner");
        Long other = persistUser("other");
        Long id = save(owner).getId();

        assertTrue(notifications.findByIdAndUserId(id, owner).isPresent());
        assertTrue(notifications.findByIdAndUserId(id, other).isEmpty());
    }

    @Test
    void markAllReadLeavesOtherUsersAlone() {
        Long owner = persistUser("reader");
        Long other = persistUser("bystander");
        save(owner);
        save(owner);
        save(other);

        assertEquals(2, notifications.markAllRead(owner));
        assertEquals(1, notifications.countByUserIdAndReadFalse(other));
    }

    @Test
    void markReadByGroupKeyTouchesOnlyThatUsersGroup() {
        Long owner = persistUser("chatter");
        Long other = persistUser("neighbour");
        saveGrouped(owner, "chat:9");
        saveGrouped(owner, "chat:8");
        saveGrouped(other, "chat:9");

        assertEquals(1, notifications.markReadByGroupKey(owner, "chat:9"));
        assertEquals(1, notifications.countByUserIdAndReadFalse(owner));
        assertEquals(1, notifications.countByUserIdAndReadFalse(other));
    }

    @Test
    void deleteByApplicationIdInKeepsOtherEntries() {
        Long landlord = persistUser("landlord");
        UserNotification about = save(landlord);
        about.setApplicationId(7L);
        notifications.saveAndFlush(about);
        Long unrelated = save(landlord).getId();

        notifications.deleteByApplicationIdIn(List.of(7L));

        assertTrue(notifications.findByIdAndUserId(about.getId(), landlord).isEmpty());
        assertTrue(notifications.findByIdAndUserId(unrelated, landlord).isPresent());
    }

    private void saveGrouped(Long userId, String groupKey) {
        UserNotification entry = save(userId);
        entry.setGroupKey(groupKey);
        notifications.saveAndFlush(entry);
    }
}
