package lk.cleanlanka.mas;

import java.util.Arrays;

import lk.cleanlanka.mas.cli.HeadlessMain;

/**
 * Entry point. Without arguments it opens the JavaFX dashboard; with {@code --headless} it
 * delegates to {@link HeadlessMain}. This class deliberately does not extend
 * {@code javafx.application.Application} so that JavaFX can be loaded from the classpath.
 */
public final class Main {

	private Main() {
	}

	public static void main(String[] args) throws Exception {
		if (args.length > 0 && args[0].equals("--headless")) {
			HeadlessMain.main(Arrays.copyOfRange(args, 1, args.length));
			return;
		}
		lk.cleanlanka.mas.ui.CleanLankaApp.launchApp(args);
	}
}
