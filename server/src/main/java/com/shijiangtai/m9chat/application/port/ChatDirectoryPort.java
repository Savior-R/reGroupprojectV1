package com.shijiangtai.m9chat.application.port;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Read-only view of M1 accounts and M2 course membership. */
public interface ChatDirectoryPort {

    List<Contact> findEligibleContacts(
            UUID accountId, UUID schoolId, boolean admin, String query, int limit);

    Optional<Contact> findEligibleContact(
            UUID accountId, UUID schoolId, boolean admin, UUID peerAccountId);

    Map<UUID, DirectoryAccount> findAccounts(Collection<UUID> accountIds);

    Map<UUID, List<SharedCourse>> sharedCourses(UUID accountId, Collection<UUID> peerIds);

    record DirectoryAccount(UUID accountId, String username, String role, UUID schoolId) {
    }

    record SharedCourse(UUID id, String name) {
    }

    record Contact(DirectoryAccount account, List<SharedCourse> sharedCourses) {
    }
}
