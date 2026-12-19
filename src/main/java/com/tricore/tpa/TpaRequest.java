package com.tricore.tpa;

import java.util.UUID;

/**
 * An immutable pending teleport request between two players.
 *
 * <p>{@code here} distinguishes the two request flavours:
 * <ul>
 *     <li>{@code here == false} — {@code /tpa}: the <em>sender</em> travels to the target.</li>
 *     <li>{@code here == true} — {@code /tpahere}: the <em>target</em> travels to the sender.</li>
 * </ul>
 *
 * @param sender    the player who issued the request
 * @param target    the player who must accept/deny it
 * @param here      {@code true} for {@code /tpahere}, {@code false} for {@code /tpa}
 * @param createdAt epoch millis the request was created (for diagnostics/ordering)
 */
public record TpaRequest(UUID sender, UUID target, boolean here, long createdAt) {
}
