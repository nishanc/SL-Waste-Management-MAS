package lk.cleanlanka.mas.sim;

import java.util.List;
import java.util.function.Consumer;

import lk.cleanlanka.mas.acl.AclMessage;
import lk.cleanlanka.mas.record.MessageRecord;
import lk.cleanlanka.mas.record.MessageRecord.Status;
import lk.cleanlanka.mas.record.SimEvent;
import lk.cleanlanka.mas.record.Snapshots.WorldSnapshot;
import madkit.kernel.Message;
import madkit.simulation.Viewer;

/**
 * MaDKit simulation {@link Viewer} (role {@code ENGINE/VIEWER}, activated by the scheduler's
 * viewer activator in {@link Phase#VIEW}) that also plays {@code monitoring/observer}.
 * <p>
 * Instead of drawing itself, it publishes an immutable {@link UiFrame} to a listener (the
 * JavaFX dashboard), which renders on the JavaFX thread. The viewer never mutates
 * simulation state and the listener never receives mutable objects. It is always
 * launched (also headless, with no listener), so message traces do not depend on whether a
 * GUI is attached.
 */
public final class WasteViewer extends Viewer {

	public static final String ID = "VIEWER";

	private final RunContext ctx;
	private final Consumer<UiFrame> listener;
	private int messageIndex;
	private int eventIndex;
	private int lastPublishedTick = -1;

	public WasteViewer(RunContext ctx, Consumer<UiFrame> listener) {
		this.ctx = ctx;
		this.listener = listener;
	}

	@Override
	public String getName() {
		return ID;
	}

	@Override
	protected void onActivation() {
		super.onActivation(); // ENGINE / VIEWER role
		ctx.directory().registerName(this, ID);
		createGroup(CleanLankaOrganization.COMMUNITY, CleanLankaOrganization.MONITORING);
		requestRole(CleanLankaOrganization.COMMUNITY, CleanLankaOrganization.MONITORING,
				CleanLankaOrganization.OBSERVER);
	}

	/** Activated in {@link Phase#MONITORING}: consumes status broadcasts addressed to observers. */
	public void observePhase() {
		Message m;
		while ((m = nextMessage()) != null) {
			if (m instanceof AclMessage acl) {
				ctx.recorder().messageReceived(acl, ID);
				ctx.recorder().messageHandled(acl, ID, Status.PROCESSED, "shown on dashboard");
			}
		}
	}

	/** Called by MaDKit's viewer activator once per tick (and once at launch). */
	@Override
	public void display() {
		render();
	}

	@Override
	public void render() {
		WorldSnapshot snap = ctx.recorder().latest();
		if (snap == null || snap.tick() == lastPublishedTick) {
			return;
		}
		lastPublishedTick = snap.tick();
		List<MessageRecord> msgs = ctx.recorder().messagesFrom(messageIndex);
		List<SimEvent> evs = ctx.recorder().eventsFrom(eventIndex);
		messageIndex += msgs.size();
		eventIndex += evs.size();
		if (listener != null) {
			listener.accept(new UiFrame(ctx.runId(), snap, msgs, evs, snap.finished()));
		}
	}
}
