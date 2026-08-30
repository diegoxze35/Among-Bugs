package org.ipn.mx.among.bugs.service;

import org.ipn.mx.among.bugs.domain.dto.response.game.SafeOptionResponse;
import org.ipn.mx.among.bugs.domain.entity.Question;
import org.ipn.mx.among.bugs.domain.entity.enums.TrickType;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

public final class TrickEngine {

	private TrickEngine() {
	}

	public record TrickResult(
			String displayText,
			int effectiveTimeLimit,
			TrickType trickType,
			String displayStyle
	) {
	}

	public record SafeOption(String text, int index) {
	}

	public static TrickResult applyQuestionTrick(Question question, long seed) {
		if (question.getTrickType() == null) {
			return new TrickResult(
					question.getQuestionText(),
					question.getTimeLimit(),
					null,
					"NORMAL"
			);
		}

		return switch (question.getTrickType()) {
			case REDUCE_TIME -> new TrickResult(
					question.getQuestionText(),
					Math.max(5, question.getTimeLimit() / 2),
					TrickType.REDUCE_TIME,
					"NORMAL"
			);
			case UPSIDE_DOWN -> new TrickResult(
					upsideDownText(question.getQuestionText()),
					question.getTimeLimit(),
					TrickType.UPSIDE_DOWN,
					"UPSIDE_DOWN"
			);
			case REVERSE_TEXT -> new TrickResult(
					new StringBuilder(question.getQuestionText()).reverse().toString(),
					question.getTimeLimit(),
					TrickType.REVERSE_TEXT,
					"REVERSED"
			);
			case SHUFFLE_WORDS -> new TrickResult(
					shuffleWords(question.getQuestionText(), seed),
					question.getTimeLimit(),
					TrickType.SHUFFLE_WORDS,
					"NORMAL"
			);
		};
	}

	public static TrickResult applyTrickType(String questionText, int timeLimit, TrickType trickType, long seed) {
		Question proxy = Question.builder()
				.questionText(questionText)
				.timeLimit(timeLimit)
				.trickType(trickType)
				.options(List.of())
				.build();
		return applyQuestionTrick(proxy, seed);
	}

	/** Orden de visualización aleatorio pero estable; index conserva el índice real para calificar respuestas. */
	public static List<SafeOptionResponse> shuffledDisplayOptions(Question question, long seed) {
		List<SafeOptionResponse> options = new ArrayList<>();
		for (int i = 0; i < question.getOptions().size(); i++) {
			options.add(new SafeOptionResponse(question.getOptions().get(i).getText(), i));
		}
		Random random = new Random(seed);
		for (int i = options.size() - 1; i > 0; i--) {
			int j = random.nextInt(i + 1);
			SafeOptionResponse tmp = options.get(i);
			options.set(i, options.get(j));
			options.set(j, tmp);
		}
		return options;
	}

	public static long optionShuffleSeed(long roomId, int round, long questionId) {
		return roomId * 97L + round * 31L + questionId * 13L;
	}

	private static String shuffleWords(String text, long seed) {
		String[] words = text.split(" ");
		Random random = new Random(seed);
		for (int i = words.length - 1; i > 0; i--) {
			int j = random.nextInt(i + 1);
			String temp = words[i];
			words[i] = words[j];
			words[j] = temp;
		}
		return String.join(" ", words);
	}

	private static String upsideDownText(String text) {
		StringBuilder result = new StringBuilder();
		for (int i = text.length() - 1; i >= 0; i--) {
			result.append(flipChar(text.charAt(i)));
		}
		return result.toString();
	}

	private static char flipChar(char c) {
		return switch (c) {
			case 'a' -> 'ɐ';
			case 'b' -> 'q';
			case 'c' -> 'ɔ';
			case 'd' -> 'p';
			case 'e' -> 'ǝ';
			case 'f' -> 'ɟ';
			case 'g' -> 'ƃ';
			case 'h' -> 'ɥ';
			case 'i' -> 'ᴉ';
			case 'j' -> 'ɾ';
			case 'k' -> 'ʞ';
			case 'l' -> 'ן';
			case 'm' -> 'ɯ';
			case 'n' -> 'u';
			case 'o' -> 'o';
			case 'p' -> 'd';
			case 'q' -> 'b';
			case 'r' -> 'ɹ';
			case 's' -> 's';
			case 't' -> 'ʇ';
			case 'u' -> 'n';
			case 'v' -> 'ʌ';
			case 'w' -> 'ʍ';
			case 'x' -> 'x';
			case 'y' -> 'ʎ';
			case 'z' -> 'z';
			case '?' -> '¿';
			case '!' -> '¡';
			case '.' -> '˙';
			case ',' -> '\'';
			case '\'' -> ',';
			case 'A' -> '∀';
			case 'B' -> 'q';
			case 'C' -> 'Ɔ';
			case 'D' -> 'p';
			case 'E' -> 'Ǝ';
			case 'F' -> 'Ⅎ';
			case 'G' -> 'פ';
			case 'H' -> 'H';
			case 'I' -> 'I';
			case 'J' -> 'ſ';
			case 'K' -> 'ʞ';
			case 'L' -> '˥';
			case 'M' -> 'W';
			case 'N' -> 'N';
			case 'O' -> 'O';
			case 'P' -> 'Ԁ';
			case 'Q' -> 'Ό';
			case 'R' -> 'ɹ';
			case 'S' -> 'S';
			case 'T' -> '┴';
			case 'U' -> '∩';
			case 'V' -> 'Λ';
			case 'W' -> 'M';
			case 'X' -> 'X';
			case 'Y' -> '⅄';
			case 'Z' -> 'Z';
			default -> c;
		};
	}
}
