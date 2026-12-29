package com.callcoach.app;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.Set;

/** Konuşma bölümünde çeşitlilik: durumlar, set türleri, sohbet konuları ve daha önce çıkanların tekrarını önleme. */
public class Variety {
    private static final Random RND = new Random();

    /** Shadowing setinin geçtiği durum. */
    static final String[] SITUATIONS = {
            "a holiday that went wrong", "a disagreement at work that ends well", "a funny misunderstanding with a neighbour",
            "moving to a new flat", "getting lost in an unfamiliar city", "cooking a meal that turned into a disaster",
            "meeting an old school friend by chance", "a delayed flight and a long night at the airport", "trying to fix something at home yourself",
            "adopting a pet", "learning to drive", "a surprise party that almost failed",
            "returning a faulty product to a shop", "a first day in a new job", "planning a weekend trip with friends",
            "a visit to the doctor", "a noisy hotel room", "a film or series you could not stop watching",
            "giving up a bad habit", "a family dinner with different opinions", "losing your phone and finding it again",
            "taking up a new sport as an adult", "a job interview", "a wedding you attended",
            "helping a stranger", "a power cut in the evening", "choosing a present for someone difficult",
            "a small lie that got complicated", "working on a project against the clock", "a concert or a match you went to",
            "complaining politely in a restaurant", "a childhood memory that still makes you laugh", "giving a friend honest advice",
            "a day without the internet", "bargaining at a market", "a camping trip in bad weather",
            "sharing a flat with someone messy", "a book that changed your mind", "saving money for something big",
            "speaking in front of a crowd", "a storm or heavy snow in the city", "a decision you had to make quickly",
    };

    /** Set türü: sırayla değişir. */
    static final String[] FORMS = {
            "12 separate sentences that different people could say in this situation; each one does something different (asks, refuses, reacts, explains, suggests, regrets, jokes, warns...)",
            "10 sentences that together tell ONE short first-person story from beginning to end, in order, each sentence continuing the previous one",
            "10 lines of ONE natural dialogue between two people, in order, each line a full sentence; do not write speaker names",
    };

    /** Koçun sohbeti açma biçimi. */
    static final String[] OPENINGS = {
            "Open with a very short personal anecdote about the topic, then ask your question.",
            "Open with a surprising but uncontroversial observation about the topic, then ask your question.",
            "Open by describing a small concrete situation and ask what the user would do.",
            "Open with a light either/or choice and ask the user to explain their pick.",
            "Open by asking about one specific moment in the user's own life related to the topic.",
            "Open with a mild opinion of your own and ask how the user sees it.",
    };

    /** Sohbet konuları, seviye 1–5. */
    static final String[][] CHAT_TOPICS = {
            {"your daily routine", "food and cooking", "your hobbies", "your weekend", "your home and neighbourhood", "music and films you like",
                    "your favourite season", "your family", "shopping habits", "a pet or an animal you like", "your breakfast", "your favourite room at home",
                    "sports you like or dislike", "your phone and the apps you use", "a good friend", "tea and coffee", "clothes you like to wear", "getting around the city",
                    "your last holiday", "birthdays", "what you do when you are tired", "a place you often go to", "the weather today", "things you are good at", "a normal evening at home"},
            {"a memorable trip", "your job and a typical workday", "childhood memories", "your plans for next year", "learning something new", "a person who influenced you",
                    "a time you got lost", "a meal you will never forget", "your first job", "a gift you gave or received", "a school teacher you remember", "a time you were very lucky",
                    "a skill you want to learn", "a film that made you cry or laugh", "a funny mistake you made", "a neighbour you remember", "a place you want to live in", "a day everything went wrong",
                    "something you are proud of", "a time you helped someone", "a tradition in your family", "something you lost", "a change you made in your life", "the best advice you got", "a dream you had as a child"},
            {"social media", "living in a city versus the countryside", "working from home", "healthy habits", "money and saving", "friendship as adults",
                    "online shopping", "being on time", "learning languages as an adult", "eating out versus cooking at home", "owning a car", "travelling alone",
                    "news and how you follow it", "sleep and rest", "giving and receiving criticism", "small talk with strangers", "having pets in a flat", "second-hand things",
                    "how to deal with stress", "planning versus being spontaneous", "neighbours and noise", "weekend work", "raising children with screens", "cooking shows and food trends", "keeping promises"},
            {"how technology changes relationships", "what makes a good education", "the future of work and AI", "tourism and local culture", "fame and influencers", "consumerism",
                    "generations and how they misunderstand each other", "why cities feel lonely", "what makes a good leader", "the value of failure", "work culture in different countries", "how advertising shapes us",
                    "why people love conspiracy stories", "public transport versus cars in big cities", "the role of art in daily life", "how languages shape thinking", "volunteering and responsibility", "competition versus cooperation",
                    "ageing societies", "why people migrate", "the pressure to be productive", "traditions worth keeping", "trust in experts", "sport as big business", "how humour differs between cultures"},
            {"should university be free", "is privacy dead in the digital age", "should AI make important decisions", "is ambition always good", "should we judge historical figures by today's values", "is happiness a choice",
                    "should voting be compulsory", "is it ever right to lie", "should there be a limit to personal wealth", "do we have free will", "should museums return artefacts", "is economic growth still a good goal",
                    "should children have smartphones", "is nostalgia harmful", "should zoos exist", "can art be separated from the artist", "should people work four days a week", "is competition good for children",
                    "should cities ban private cars", "is social media a public space", "should we live much longer if science allows it", "is tolerance without limits possible", "do experts have too much power", "should space exploration be a priority", "is common sense really common"},
    };

    /** Listeden, son çıkanlar arasında olmayan rastgele bir öğe seçer; hepsi çıkmışsa en eski çıkanı verir. */
    static String pick(String[] all, List<String> recent) {
        List<String> fresh = new ArrayList<>();
        for (String s : all) if (!recent.contains(s)) fresh.add(s);
        if (!fresh.isEmpty()) return fresh.get(RND.nextInt(fresh.size()));
        String oldest = all[0];
        for (String s : all) if (recent.lastIndexOf(s) < recent.lastIndexOf(oldest)) oldest = s;
        return oldest;
    }

    static String any(String[] all) { return all[RND.nextInt(all.length)]; }

    /** İki cümle aynı ya da neredeyse aynı mı (ortak kelime oranı en az %70). */
    static boolean similar(String a, String b) {
        Set<String> x = wordSet(a), y = wordSet(b);
        if (x.isEmpty() || y.isEmpty()) return false;
        int common = 0;
        for (String w : x) if (y.contains(w)) common++;
        return common >= 0.7 * (x.size() + y.size() - common);
    }

    private static Set<String> wordSet(String s) {
        Set<String> out = new HashSet<>();
        for (String w : s.toLowerCase(Locale.US).replaceAll("['’]", "").split("[^a-z0-9]+")) if (!w.isEmpty()) out.add(w);
        return out;
    }

    /** Daha önce çalışılmış ya da set içinde tekrarlanan cümleleri eler; en fazla 10 cümle döner. Geriye çok az kalırsa seti olduğu gibi bırakır. */
    static JSONArray withoutRepeats(JSONArray items, List<String> practised) {
        List<String> seen = new ArrayList<>(practised);
        JSONArray out = new JSONArray();
        for (int i = 0; i < items.length() && out.length() < 10; i++) {
            JSONObject o = items.optJSONObject(i);
            String en = o == null ? "" : o.optString("en").trim();
            if (en.isEmpty()) continue;
            boolean repeat = false;
            for (String s : seen) if (similar(s, en)) { repeat = true; break; }
            if (repeat) continue;
            seen.add(en);
            out.put(o);
        }
        return out.length() >= 6 ? out : items;
    }

    /** Metindeki son soru cümlesi; soru yoksa "". */
    static String lastQuestion(String text) {
        int q = text.lastIndexOf('?');
        if (q < 0) return "";
        int st = q;
        while (st > 0 && ".!?".indexOf(text.charAt(st - 1)) < 0) st--;
        return text.substring(st, q + 1).trim();
    }

    /** Cümlenin ilk n kelimesi. */
    static String opener(String text, int n) {
        String[] w = text.trim().split("\\s+");
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < Math.min(n, w.length); i++) b.append(i > 0 ? " " : "").append(w[i]);
        return b.toString();
    }

    /** Listenin son n öğesi, talimata eklenecek biçimde. */
    static String bullets(List<String> list, int n) {
        StringBuilder b = new StringBuilder();
        for (int i = Math.max(0, list.size() - n); i < list.size(); i++) b.append("\n- ").append(list.get(i));
        return b.toString();
    }
}
