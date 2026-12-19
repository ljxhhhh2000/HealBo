package com.healbo.ai;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

@Component
public class EmergencyRuleEngine {
    public static final String VERSION = "1.2";
    private static final String EMERGENCY_MESSAGE =
        "检测到可能危及生命的症状，请立即拨打 120 或前往急诊，不要继续自助挂号。";
    private static final EmergencyRule EMERGENCY = new EmergencyRule(true, EMERGENCY_MESSAGE);

    private static final List<Pattern> RULES = List.of(
        Pattern.compile("(?:胸口|胸部|心前区|胸痛|胸口疼|胸部疼).{0,8}"
            + "(?:很痛|剧痛|剧烈疼痛|疼痛难忍|痛得厉害|痛的厉害|很严重|严重|剧烈|疼得受不了|痛得受不了|受不了)|"
            + "(?:严重|剧烈|特别|非常|很|真的|实在).{0,4}(?:胸痛|胸口痛|胸口疼|胸部疼痛)|"
            + "(?:severe|verysevere|intense|unbearable|reallybad).{0,12}"
            + "(?:chestpain|paininthechest|chest.{0,6}pain)|"
            + "(?:chestpain|paininthechest|chest.{0,6}pain).{0,12}"
            + "(?:severe|issevere|reallybad|unbearable)"),
        Pattern.compile("(?:胸痛|胸口痛|胸口疼|chestpain|paininthechest|chest.{0,6}pain).{0,24}"
            + "(?:放射|扩散|牵扯|窜到|传到|疼到|痛到|辐射|radiat\\w*|spread\\w*).{0,20}"
            + "(?:左臂|左手|左肩|后背|背部|leftarm|lefthand|leftshoulder|back)|"
            + "(?:放射|扩散|牵扯|窜到|传到|疼到|痛到|辐射|radiat\\w*|spread\\w*).{0,20}"
            + "(?:左臂|左手|左肩|后背|背部|leftarm|lefthand|leftshoulder|back).{0,24}"
            + "(?:胸痛|胸口痛|胸口疼|chestpain|paininthechest)"),
        Pattern.compile("(?:胸闷|胸口发闷|chesttightness|tightchest|胸痛|胸口痛|chestpain|paininthechest).{0,24}"
            + "(?:呼吸困难|呼吸不畅|喘不上气|喘不过气|breathingdifficulty|troublebreathing|"
            + "shortnessofbreath|shortofbreath|difficultybreathing|strugglingtobreathe)|"
            + "(?:呼吸困难|呼吸不畅|喘不上气|喘不过气|breathingdifficulty|troublebreathing|"
            + "shortnessofbreath|shortofbreath|difficultybreathing|strugglingtobreathe).{0,24}"
            + "(?:胸闷|胸口发闷|chesttightness|tightchest|胸痛|胸口痛|chestpain|paininthechest)"),
        Pattern.compile("失去意识|意识丧失|昏迷|不省人事|晕倒|晕厥|无法唤醒|无法叫醒|叫不醒|不能唤醒|不能叫醒|"
            + "很难叫醒|难以唤醒|不易叫醒|unconscious|coma|cannotwake|cannotbewoken|unabletowake|"
            + "unabletoawaken|cannotawak|difficulttowake|difficulttoawaken|hardtowake|passedout|lossofconsciousness"),
        Pattern.compile("口角歪斜|嘴角歪斜|说话含糊|言语不清|说话不清|"
            + "(?:一侧|左边|右侧|右边|左半边|右半边)(?:肢体|手脚|手臂|腿脚|身体|半身).{0,6}"
            + "(?:突然|骤然|一下子|忽然)?(?:无力|没力|不能动|动不了|麻木)|"
            + "一侧无力|偏瘫|半身不遂|面瘫|facialdroop|slurredspeech|onesidedweakness|"
            + "(?:sudden|suddenonset|acutely).{0,12}(?:weakness|weak).{0,16}(?:oneside|onesided)|"
            + "(?:oneside|onesided).{0,24}(?:sudden|suddenonset|acutely|started|began).{0,12}(?:weakness|weak)|"
            + "(?:oneside|onesided).{0,24}(?:weakness|weak).{0,24}(?:sudden|suddenonset|acutely|started|began)|"
            + "(?:weakness|weak).{0,16}(?:oneside|onesided).{0,24}(?:sudden|suddenonset|acutely|started|began)|"
            + "(?:left|right)side.{0,12}(?:weakness|weak|numb|paralyzed)"),
        Pattern.compile("(?:严重|剧烈|非常|极度|十分|很|大口|不停|突然|快要).{0,6}"
            + "(?:呼吸困难|喘不上气|喘不过气|窒息)|(?:呼吸困难|喘不上气|喘不过气).{0,6}"
            + "(?:严重|剧烈|非常|极度|十分|很|快要窒息)|"
            + "(?:呼吸困难|喘不上气|喘不过气|breathingdifficulty|difficultybreathing|"
            + "shortnessofbreath|troublebreathing).{0,16}"
            + "(?:还没有|尚未|仍未|仍然没有|没有|没|未能|没能|未|还|仍|hasnot|hasnt|havenot|havent|isnt|arent|wasnt|werent|notyet|not)"
            + ".{0,4}(?:缓解|停止|恢复|好转|resolved|stopped|recovered)|"
            + "severe.{0,20}(?:breathingdifficulty|shortnessofbreath|difficultybreathing)|"
            + "strugglingtobreathe|gaspingforair"),
        Pattern.compile("大量出血|出血不止|血流不止|失血过多|持续出血|血一直流|血不停|"
            + "(?:出血|血).{0,16}(?:还没有|尚未|仍未|仍然没有|没有|没|未能|没能|未).{0,4}(?:停止|止血|控制)|"
            + "(?:heavy|severe).{0,8}bleeding|"
            + "(?:bleeding|blood).{0,24}(?:hasnot|hasnt|havenot|havent|notyet|hasyetto|cannot|cant|couldnt|wont|willnot)"
            + ".{0,12}(?:stop|stopped|becontrolled|controlled)|"
            + "bleedingheavily|uncontrolledbleeding|bloodkeepsflowing|bleedingwontstop|"
            + "bleedingwillnotstop|cannotstopthebleeding|(?:血|blood).{0,16}止不住|"
            + "(?:止不住|停不下).{0,8}(?:血|bleeding)|"
            + "bleeding.{0,20}(?:cannot|cant|wont|willnot|doesnot|doesnt|dont).{0,16}"
            + "(?:stop|stopped|becontrolled|control)|"
            + "(?:cannot|cant|wont|willnot|doesnot|doesnt|dont).{0,16}(?:stop|stopped|becontrolled|control)"
            + ".{0,12}(?:bleeding|blood)")
    );

    private static final Pattern SYMPTOM_ANCHORS = Pattern.compile(
        "胸口|胸部|心前区|胸痛|胸闷|chest|失去意识|意识丧失|昏迷|coma|晕倒|晕厥|无法唤醒|无法叫醒|"
            + "叫不醒|不能唤醒|不能叫醒|unconscious|cannotwake|cannotbewoken|unabletowake|cannotawak|"
            + "passedout|lossofconsciousness|口角|嘴角|说话含糊|言语不清|说话不清|无力|没力|不能动|"
            + "动不了|麻木|偏瘫|半身不遂|面瘫|facialdroop|slurredspeech|onesidedweakness|weakness|"
            + "呼吸困难|呼吸不畅|喘不上气|喘不过气|窒息|breathingdifficulty|shortnessofbreath|"
            + "shortofbreath|difficultybreathing|strugglingtobreathe|difficulttowake|difficulttoawaken|hardtowake|"
            + "出血|血|bleeding|blood|radiat|spread|放射|扩散|左臂|左肩|后背|背部|止不住");
    private static final List<Pattern> SYMPTOM_MATCH_PATTERNS = symptomMatchPatterns();

    private static final Pattern CLAUSE_BOUNDARY = Pattern.compile(
        "[,，.。!！?？;；:：、\\n\\r]+|(?:但是|但|不过|然而|现在|目前|随后|然后|并且|而且|同时|且|"
            + "\\bbut\\b|\\bhowever\\b|\\band\\b|\\bnow\\b|\\bcurrently\\b|\\bthen\\b)");
    private static final Pattern DENIAL = Pattern.compile("\\b(?:denies|denied)\\b");
    private static final Pattern ASSERTIVE_CLAUSE = Pattern.compile(
        "^(?:thepatient|patient|they|he|she)?(?:now|currently|still)?(?:has|have|is|with)(?=\\p{L})");
    private static final Pattern HISTORY = Pattern.compile(
        "\\d+(?:分钟|小时|天|周|月|年)前|之前|以前|过去|曾经|当时|有过|"
            + "(?:失去意识|昏迷|晕倒|晕厥|胸痛|出血|呼吸困难)过|"
            + "previously|formerly|inthepast|usedto|had|ago|yesterday|last(?:night|week|month|year)|historyof");
    private static final Pattern RESOLVED = Pattern.compile(
        "(?:已经|已)(?:完全|逐渐)?(?:恢复|缓解|好转|消失|停止|痊愈|稳定)|"
            + "(?:恢复|缓解|好转|消失|停止|痊愈|好了)(?:了|啦)?$|"
            + "now(?:feels)?(?:better|fine|normal|recovered)|resolved|recovered|nolonger|notanymore|"
            + "stopped|hasstopped|overnow");
    private static final Pattern NEGATED_RESOLUTION = Pattern.compile(
        "(?:没有|没|未能|没能|未|尚未|仍|仍然|依旧|还)(?:有)?(?:完全|逐渐)?"
            + "(?:恢复|缓解|好转|消失|停止|痊愈|稳定)?$|"
            + "(?:not|never|hasnot|hasnt|havenot|havent|doesnot|doesnt|didnot|didnt|isnt|arent|wasnt|werent|cannot|cant|couldnt|wont|willnot)"
            + "(?:yet|been|be)?(?:fully|completely)?(?:stopped|controlled|resolved|recovered)|"
            + "(?:still|currently)(?:has|have|is)?(?:not|never)$");
    // A time of onset does not imply resolution. Keep this separate from recurrence
    // so that it cannot override an explicit denial or a later recovery.
    private static final Pattern ONGOING = Pattern.compile(
        "(?:至今|到现在|一直|仍然|尚|仍|还|依旧|持续)(?:未|没|没有|不|无法|不能|在|持续|处于|有|是|醒不过来)"
            + "|持续至今|一直持续|未醒|未苏醒|未缓解|未恢复|未停止|still|ongoing");
    private static final Pattern CURRENT_AGAIN = Pattern.compile(
        "又|再次|重新|现在仍|目前仍|依旧|仍然|again|still|recurred|returned");
    private static final Pattern DIRECT_NEGATION = Pattern.compile(
        "(?:没有|没|无|未|否认|并非|不是|并不|从未|不曾|不会再|未有)"
            + "(?:感到|感觉|察觉到|出现|发生|有|过|任何|明显的?|持续的?|严重|上述|这些|该|"
            + "右侧|右边|左侧|左边|一侧|肢体|手脚|手臂|腿脚|身体|半身){0,4}$|"
            + "(?:no|not|never|without|denies|denied|dont|donot|doesnt|doesnot|didnt|didnot|"
            + "hasnt|hasnot|havent|havenot|wasnt|wasnot|isnt|isnot|arent|arenot)"
            + "(?:any|a|an|the|signsof|symptomsof|historyof|lossof|have|has|had|been|experienced|"
            + "developed|showing|having|severe|very|intense|bad|terrible|significant|mild|slight)*$");
    private static final Pattern NEGATION_SCOPE = Pattern.compile(
        "(?:没有|没|无|未|否认|从未|不再|no|not|never|without|denies|denied|dont|donot|doesnt|doesnot|"
            + "didnt|didnot|hasnt|hasnot|havent|havenot)");
    private static final Pattern COORDINATED_CLAUSE = Pattern.compile(
        "或|或者|以及|和|及|还是|or|nor|and");
    private static final Pattern NEGATED_MATCH = Pattern.compile(
        "(?:不|没有|没|无|并非|不是)(?:太|很|特别|非常)?(?:严重|剧烈|痛|疼)");
    private static final Pattern POST_NEGATION = Pattern.compile(
        "^(?:的情况|的症状|这一情况|这一症状|thesymptom|this)?(?:已经|已)?(?:疼痛|痛|疼)?"
            + "(?:(?:不|没有|没|并非|不是)(?:太|很|特别|非常)?(?:严重|剧烈|痛|疼)|"
            + "没有|未|不存在|不成立|未发生|未出现|hasnot|havenot|didnot|doesnot|wasnot|isnot|"
            + "isnotpresent|wasnotpresent|never)");

    public EmergencyRule evaluate(String symptoms) {
        if (symptoms == null || symptoms.isBlank()) {
            return EmergencyRule.clear();
        }
        String currentText = currentClauses(symptoms).stream()
            .collect(Collectors.joining());
        return RULES.stream().anyMatch(rule -> rule.matcher(currentText).find())
            ? EMERGENCY : EmergencyRule.clear();
    }

    private static List<String> currentClauses(String symptoms) {
        String normalized = Normalizer.normalize(symptoms, Normalizer.Form.NFKC)
            .toLowerCase(Locale.ROOT)
            .replaceAll("[^\\p{L}\\p{N}\\s,，.。!！?？;；:：、\\n\\r-]", "");
        Matcher boundary = CLAUSE_BOUNDARY.matcher(normalized);
        List<String> rawClauses = new ArrayList<>();
        List<String> separators = new ArrayList<>();
        int clauseStart = 0;
        while (boundary.find()) {
            rawClauses.add(normalized.substring(clauseStart, boundary.start()));
            separators.add(compact(boundary.group()));
            clauseStart = boundary.end();
        }
        rawClauses.add(normalized.substring(clauseStart));

        List<String> current = new ArrayList<>();
        for (int index = 0; index < rawClauses.size(); index++) {
            String rawClause = rawClauses.get(index);
            String clause = compact(rawClause);
            boolean coordinatedDenial = index > 0 && "and".equals(separators.get(index - 1))
                && DENIAL.matcher(rawClauses.get(index - 1)).find()
                && !ASSERTIVE_CLAUSE.matcher(clause).find();
            if (!clause.isEmpty()) {
                boolean currentAgain = CURRENT_AGAIN.matcher(clause).find();
                boolean resolved = RESOLVED.matcher(clause).find()
                    && !NEGATED_RESOLUTION.matcher(clause).find();
                boolean ongoing = ONGOING.matcher(clause).find()
                    || (index + 1 < rawClauses.size()
                        && ONGOING.matcher(compact(rawClauses.get(index + 1))).lookingAt());
                if ((currentAgain || ((!HISTORY.matcher(clause).find() || ongoing) && !resolved))
                    && !containsOnlyNegatedEmergencyMatches(clause, coordinatedDenial)) {
                    current.add(clause);
                }
            }
        }
        return current;
    }

    private static List<Pattern> symptomMatchPatterns() {
        List<Pattern> patterns = new ArrayList<>(RULES);
        patterns.add(SYMPTOM_ANCHORS);
        return List.copyOf(patterns);
    }

    private static boolean containsOnlyNegatedEmergencyMatches(String clause, boolean coordinatedDenial) {
        boolean foundSymptomMatch = false;
        for (Pattern rule : SYMPTOM_MATCH_PATTERNS) {
            Matcher matcher = rule.matcher(clause);
            while (matcher.find()) {
                foundSymptomMatch = true;
                if (!coordinatedDenial && !isNegated(clause, matcher.start(), matcher.end())) {
                    return false;
                }
            }
        }
        return foundSymptomMatch;
    }

    private static boolean isNegated(String clause, int start, int end) {
        String prefix = clause.substring(0, start);
        String suffix = clause.substring(end);
        if (NEGATED_MATCH.matcher(clause.substring(start, end)).find()
            || DIRECT_NEGATION.matcher(prefix).find()
            || (!NEGATED_RESOLUTION.matcher(suffix).find() && POST_NEGATION.matcher(suffix).find())) {
            return true;
        }
        Matcher negation = NEGATION_SCOPE.matcher(prefix);
        if (!negation.find()) {
            return false;
        }
        String afterNegation = prefix.substring(negation.end());
        return COORDINATED_CLAUSE.matcher(afterNegation).find()
            && !CURRENT_AGAIN.matcher(afterNegation).find()
            && !CLAUSE_BOUNDARY.matcher(afterNegation).find();
    }

    private static String compact(String value) {
        return value.replaceAll("[\\s\\p{Punct}]+", "");
    }
}
