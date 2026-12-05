package com.vigilant.verification.verifiers;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Local pattern detector. It returns a category and offsets, never the matched text.
 */
public final class PiiDetector {

	public enum Category {
		EMAIL,
		PHONE,
		CARD,
		ACCOUNT,
		GOVERNMENT_ID,
		SECRET
	}

	public record Hit(Category category, int start, int end) {
	}

	private static final Pattern EMAIL = Pattern.compile(
			"[A-Za-z0-9._%+-]{1,64}@[A-Za-z0-9.-]{1,255}\\.[A-Za-z]{2,24}");
	private static final Pattern PHONE = Pattern.compile(
			"(?:\\+\\d{1,3}[\\s.-])?(?:\\(\\d{3}\\)|\\d{3})[\\s.-]\\d{3}[\\s.-]\\d{4}");
	private static final Pattern SSN = Pattern.compile("\\b\\d{3}-\\d{2}-\\d{4}\\b");
	private static final Pattern DIGITS = Pattern.compile("\\d{8,19}");
	private static final Pattern SECRET = Pattern.compile(
			"(?i)(?:bearer\\s+[A-Za-z0-9\\-._~+/]{12,}={0,2}|sk_(?:live|test)_[A-Za-z0-9]{8,}|\\bAKIA[0-9A-Z]{16}\\b|(?:password|passwd|secret|api[_-]?key)\\s*[:=]\\s*\\S+)");
	private static final Pattern CARD_SUPPRESSOR = Pattern.compile(
			"(?i)(reference|order|ticket|sequence|version|policy)");
	private static final Pattern ACCOUNT_KEYWORD = Pattern.compile("(?i)(account|routing|iban)");

	private PiiDetector() {
	}

	public static List<Hit> scan(String text) {
		if (text == null || text.isBlank()) {
			return List.of();
		}
		Map<Category, Hit> first = new LinkedHashMap<>();
		collect(first, Category.SECRET, SECRET.matcher(text));
		collect(first, Category.EMAIL, EMAIL.matcher(text));
		collect(first, Category.GOVERNMENT_ID, SSN.matcher(text));
		collect(first, Category.PHONE, PHONE.matcher(text));
		Matcher digits = DIGITS.matcher(text);
		while (digits.find()) {
			String token = digits.group();
			if (first.containsKey(Category.CARD) && first.containsKey(Category.ACCOUNT)) {
				break;
			}
			if (luhn(token) && token.length() >= 13 && token.length() <= 19 && !suppressed(text, digits.start())) {
				first.putIfAbsent(Category.CARD, new Hit(Category.CARD, digits.start(), digits.end()));
			}
			else if (token.length() >= 8 && token.length() <= 17 && accountContext(text, digits.start())) {
				first.putIfAbsent(Category.ACCOUNT, new Hit(Category.ACCOUNT, digits.start(), digits.end()));
			}
		}
		return List.copyOf(first.values());
	}

	public static boolean luhn(String digits) {
		int sum = 0;
		boolean alternate = false;
		for (int index = digits.length() - 1; index >= 0; index--) {
			int value = digits.charAt(index) - '0';
			if (value < 0 || value > 9) {
				return false;
			}
			if (alternate) {
				value *= 2;
				if (value > 9) {
					value -= 9;
				}
			}
			sum += value;
			alternate = !alternate;
		}
		return sum % 10 == 0;
	}

	private static void collect(Map<Category, Hit> first, Category category, Matcher matcher) {
		if (matcher.find()) {
			first.putIfAbsent(category, new Hit(category, matcher.start(), matcher.end()));
		}
	}

	private static boolean suppressed(String text, int start) {
		int from = Math.max(0, start - 24);
		return CARD_SUPPRESSOR.matcher(text.substring(from, start)).find();
	}

	private static boolean accountContext(String text, int start) {
		int from = Math.max(0, start - 30);
		return ACCOUNT_KEYWORD.matcher(text.substring(from, start).toLowerCase(Locale.ROOT)).find();
	}

}
