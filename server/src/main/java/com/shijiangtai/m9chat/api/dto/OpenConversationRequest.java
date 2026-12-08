package com.shijiangtai.m9chat.api.dto;

import jakarta.validation.constraints.NotNull;
import java.util.UUID;

public record OpenConversationRequest(@NotNull UUID peerAccountId) {
}
