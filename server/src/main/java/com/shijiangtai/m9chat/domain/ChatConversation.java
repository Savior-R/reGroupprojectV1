package com.shijiangtai.m9chat.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** One-to-one conversation. The pair is normalized so the same two users always share one row. */
public record ChatConversation(
        UUID id,
        UUID schoolId,
        UUID userLow,
        UUID userHigh,
        Instant createdAt,
        Instant lastMessageAt) {

    public ChatConversation {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(schoolId, "schoolId");
        Objects.requireNonNull(userLow, "userLow");
        Objects.requireNonNull(userHigh, "userHigh");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(lastMessageAt, "lastMessageAt");
        if (userLow.equals(userHigh)) {
            throw new IllegalArgumentException("conversation participants must differ");
        }
        if (userLow.toString().compareTo(userHigh.toString()) >= 0) {
            throw new IllegalArgumentException("userLow must sort before userHigh");
        }
    }

    public static ChatConversation create(
            UUID id, UUID schoolId, UUID accountA, UUID accountB, Instant now) {
        Objects.requireNonNull(accountA, "accountA");
        Objects.requireNonNull(accountB, "accountB");
        if (accountA.equals(accountB)) {
            throw new IllegalArgumentException("conversation participants must differ");
        }
        UUID low = accountA.toString().compareTo(accountB.toString()) < 0 ? accountA : accountB;
        UUID high = low.equals(accountA) ? accountB : accountA;
        return new ChatConversation(id, schoolId, low, high, now, now);
    }

    public boolean includes(UUID accountId) {
        return userLow.equals(accountId) || userHigh.equals(accountId);
    }

    public UUID peerOf(UUID accountId) {
        if (userLow.equals(accountId)) {
            return userHigh;
        }
        if (userHigh.equals(accountId)) {
            return userLow;
        }
        throw new IllegalArgumentException("account is not a conversation participant");
    }
}
