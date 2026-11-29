package lk.cleanlanka.mas.model;

/** The two waste streams handled by the council. */
public enum WasteType {
	RECYCLABLE("Recyclable"),
	RESIDUAL("Residual");

	private final String label;

	WasteType(String label) {
		this.label = label;
	}

	public String label() {
		return label;
	}
}
