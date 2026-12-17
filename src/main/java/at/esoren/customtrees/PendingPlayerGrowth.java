package at.esoren.customtrees;


import org.bukkit.entity.Player;

/** A player's catalyst growth that is scheduled but not yet placed: its catalyst reservation, the refund if it fails, and whether it was denied, aborted or already refunded. */
final class PendingPlayerGrowth {
    boolean denied;
    final Player player;
    final CatalystUseLimiter.Reservation reservation;
    final GiantSaplingListener.Refund refund;
    boolean aborted;
    boolean refunded;

    PendingPlayerGrowth(Player player, CatalystUseLimiter.Reservation reservation, GiantSaplingListener.Refund refund) {
        this.player = player;
        this.reservation = reservation;
        this.refund = refund;
    }
}
