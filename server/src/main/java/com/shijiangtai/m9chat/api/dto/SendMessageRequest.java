package com.shijiangtai.m9chat.api.dto;

/** Body validation lives in {@code ChatApplicationService} so errors use CHAT_MESSAGE_INVALID. */
public record SendMessageRequest(String body, String clientMessageId) {
}
