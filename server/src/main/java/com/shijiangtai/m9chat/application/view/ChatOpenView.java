package com.shijiangtai.m9chat.application.view;

/** Result of opening a conversation: the view plus whether this call created it. */
public record ChatOpenView(ChatConversationView conversation, boolean created) {
}
