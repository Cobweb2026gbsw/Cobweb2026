package com.drewdrew0414.domain.community;

import java.text.Normalizer;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** 원문을 보존하면서 AI에 보낼 만한 분량의 서로 다른 문장이 있는지 판정합니다. */
final class PostSummaryEligibility {
    private static final int MIN_LETTERS = 300;
    private static final Pattern LETTERS = Pattern.compile("\\p{L}+");
    private static final int WINDOW = 6;
    private static final Set<String> KEYBOARD_TRIPLES = keyboardTriples();

    private PostSummaryEligibility() {}

    static boolean accepts(String body) {
        if (body == null || body.length() < MIN_LETTERS) return false;
        String text = Normalizer.normalize(body, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        long visible = text.codePoints().filter(c -> !Character.isWhitespace(c) && !Character.isSpaceChar(c)).count();
        var words = LETTERS.matcher(text);
        var letters = new StringBuilder();
        int singleLetters = 0;
        while (words.find()) {
            String token = words.group();
            if (keyboardMash(token)) continue;
            int before = letters.length();
            token.codePoints().filter(c -> Character.UnicodeScript.of(c) != Character.UnicodeScript.HANGUL
                || (c >= 0xAC00 && c <= 0xD7A3)).forEach(letters::appendCodePoint);
            if (letters.codePointCount(before, letters.length()) == 1) singleLetters++;
        }
        int[] prose = letters.codePoints().toArray();
        // 공백·기호·낱자나 한 글자씩 띄운 문자열로 분량을 채운 경우입니다.
        if (prose.length < MIN_LETTERS || prose.length * 2L < visible || singleLetters * 5L > prose.length * 4L) return false;
        // 어절 경계를 제거한 여섯 글자 조각의 다양성으로 반복 문구·줄·문단을 찾습니다.
        int windows = prose.length - WINDOW + 1;
        var distinct = new HashSet<String>();
        for (int i = 0; i < windows; i++) {
            distinct.add(new String(prose, i, WINDOW));
            if (distinct.size() * 5L >= windows * 2L) return true;
        }
        return false;
    }

    private static boolean keyboardMash(String token) {
        if (token.length() < 3 || !token.chars().allMatch(c -> c >= 'a' && c <= 'z')) return false;
        if (token.length() > 48) return true;
        int rowTriples = 0;
        int consonants = 0;
        for (int i = 0; i < token.length(); i++) {
            consonants = "aeiouy".indexOf(token.charAt(i)) >= 0 ? 0 : consonants + 1;
            if (consonants >= 5) return true;
            if (i >= 2 && KEYBOARD_TRIPLES.contains(token.substring(i - 2, i + 1))) rowTriples++;
        }
        return rowTriples * 2 >= token.length() - 2;
    }

    private static Set<String> keyboardTriples() {
        var triples = new HashSet<String>();
        for (String row : new String[]{"qwertyuiop","asdfghjkl","zxcvbnm","qazwsxedcrfvtgbyhnujmikolp"}) {
            for (int i = 0; i + 3 <= row.length(); i++) {
                String triple = row.substring(i, i + 3);
                triples.add(triple);
                triples.add(new StringBuilder(triple).reverse().toString());
            }
        }
        return Set.copyOf(triples);
    }
}
