package com.shijiangtai.m9chat.application.view;

import java.util.List;

/** Ascending message page; {@code hasMore} means older messages exist before the first item. */
public record ChatThreadView(List<ChatMessageView> items, boolean hasMore) {
}
