package com.tricore.trade;

import java.util.UUID;

/** A pending /trade request awaiting the target's decision (mirrors TpaRequest). */
public record TradeRequest(UUID sender, UUID target, long sentAt) {}
