package com.shijiangtai.m9chat.application.port;

import java.util.UUID;

public interface ChatPresencePort {

    boolean isOnline(UUID accountId);
}
