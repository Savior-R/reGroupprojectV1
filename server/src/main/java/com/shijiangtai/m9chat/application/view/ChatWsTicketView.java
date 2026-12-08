package com.shijiangtai.m9chat.application.view;

import java.time.Instant;

public record ChatWsTicketView(String ticket, Instant expiresAt) {
}
