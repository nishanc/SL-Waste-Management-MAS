package lk.cleanlanka.mas.model;

/**
 * Immutable pair of waste quantities in kilograms. Construction rejects negative
 * quantities (beyond floating-point noise), which enforces non-negativity everywhere a
 * {@code Load} is produced.
 */
public record Load(double recyclable, double residual) {

	public static final double EPS = 1e-6;
	public static final Load ZERO = new Load(0, 0);

	public Load {
		if (Double.isNaN(recyclable) || Double.isNaN(residual)) {
			throw new IllegalArgumentException("NaN waste quantity");
		}
		if (recyclable < -EPS || residual < -EPS) {
			throw new IllegalArgumentException("Negative waste quantity: " + recyclable + ", " + residual);
		}
		recyclable = Math.max(0, recyclable);
		residual = Math.max(0, residual);
	}

	public static Load of(WasteType type, double kg) {
		return type == WasteType.RECYCLABLE ? new Load(kg, 0) : new Load(0, kg);
	}

	public double get(WasteType type) {
		return type == WasteType.RECYCLABLE ? recyclable : residual;
	}

	public Load with(WasteType type, double kg) {
		return type == WasteType.RECYCLABLE ? new Load(kg, residual) : new Load(recyclable, kg);
	}

	public Load plus(Load o) {
		return new Load(recyclable + o.recyclable, residual + o.residual);
	}

	/** Subtraction; throws if the result would be negative. */
	public Load minus(Load o) {
		return new Load(recyclable - o.recyclable, residual - o.residual);
	}

	public double total() {
		return recyclable + residual;
	}

	public boolean isEmpty() {
		return total() <= EPS;
	}

	@Override
	public String toString() {
		return String.format(java.util.Locale.ROOT, "R %.1f kg / W %.1f kg", recyclable, residual);
	}
}
