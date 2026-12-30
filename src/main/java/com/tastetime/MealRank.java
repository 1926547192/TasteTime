package com.tastetime;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class MealRank {
    private static final int MAX_RESULTS = 3;
    private static final int RECENT_EVENT_LIMIT = 60;

    /**
     * 简化规则按价格、编号排序；正式规则先排预算内，再按原始总分、编号排序。
     * 不修改调用者传入的列表，同一编号只保留排在前面的一项。
     */
    public static List<Pick> pickTopThree(List<Pick> candidates, boolean simple) {
        List<Pick> sorted = new ArrayList<Pick>();
        if (candidates != null) {
            for (Pick candidate : candidates) {
                if (candidate != null && candidate.getDish() != null) {
                    sorted.add(candidate);
                }
            }
        }

        if (simple) {
            sorted.sort(Comparator
                .comparingInt((Pick pick) -> pick.getDish().getPrice())
                .thenComparing(pick -> pick.getDish().getId()));
        } else {
            sorted.sort(Comparator
                .comparing(Pick::isOver)
                .thenComparing(Comparator.comparingInt(Pick::getScore).reversed())
                .thenComparing(pick -> pick.getDish().getId()));
        }

        List<Pick> result = new ArrayList<Pick>();
        Set<String> usedIds = new HashSet<String>();
        for (Pick candidate : sorted) {
            if (!usedIds.add(candidate.getDish().getId())) {
                continue;
            }
            result.add(candidate);
            if (result.size() == MAX_RESULTS) {
                break;
            }
        }
        return result;
    }

    /**
     * 在总分的两倍上加 50，再限制在 0 到 99。只用于页面显示，不参与排序。
     */
    public static int toMatch(int score) {
        long match = 50L + 2L * score;
        if (match < 0) {
            return 0;
        }
        if (match > 99) {
            return 99;
        }
        return (int) match;
    }

    /**
     * 取最近 60 条已知菜品且动作为 like/dislike 的事件，分别整理喜好和摘要。
     */
    public static Profile buildProfile(List<Event> events, List<Dish> menu) {
        Map<String, Dish> dishes = new LinkedHashMap<String, Dish>();
        if (menu != null) {
            for (Dish dish : menu) {
                if (dish != null && dish.getId() != null) {
                    dishes.put(dish.getId(), dish);
                }
            }
        }

        List<Event> validEvents = new ArrayList<Event>();
        if (events != null) {
            for (Event event : events) {
                if (event == null || event.getDishId() == null) {
                    continue;
                }
                if (!dishes.containsKey(event.getDishId())) {
                    continue;
                }
                String action = event.getAction();
                if (!"like".equals(action) && !"dislike".equals(action)) {
                    continue;
                }
                validEvents.add(event);
            }
        }

        Set<String> liked = new LinkedHashSet<String>();
        Set<String> disliked = new LinkedHashSet<String>();
        Map<String, Integer> tagCounts = new LinkedHashMap<String, Integer>();
        Map<String, Integer> categoryCounts = new LinkedHashMap<String, Integer>();
        int likeCount = 0;

        int first = Math.max(0, validEvents.size() - RECENT_EVENT_LIMIT);
        for (int i = first; i < validEvents.size(); i++) {
            Event event = validEvents.get(i);
            String id = event.getDishId();
            if ("dislike".equals(event.getAction())) {
                disliked.add(id);
                continue;
            }

            liked.add(id);
            likeCount++;
            Dish dish = dishes.get(id);
            if (dish.getCategory() != null) {
                categoryCounts.merge(dish.getCategory(), 1, Integer::sum);
            }
            if (dish.getTags() != null) {
                Set<String> dishTags = new LinkedHashSet<String>();
                for (String tag : dish.getTags()) {
                    if (tag != null) {
                        dishTags.add(tag);
                    }
                }
                for (String tag : dishTags) {
                    tagCounts.merge(tag, 1, Integer::sum);
                }
            }
        }

        Summary summary = new Summary(
            likeCount,
            mostCommon(tagCounts, 4),
            mostCommon(categoryCounts, 2)
        );
        return new Profile(liked, disliked, summary);
    }

    /**
     * 喜欢过加 3，拒绝过减 5；同一道菜的每种动作最多生效一次。
     */
    public static int historyScore(Dish dish, Profile profile) {
        if (dish == null || profile == null) {
            return 0;
        }
        int score = 0;
        if (profile.getLiked().contains(dish.getId())) {
            score += 3;
        }
        if (profile.getDisliked().contains(dish.getId())) {
            score -= 5;
        }
        return score;
    }

    /**
     * 去掉本轮已展示的菜。菜单全部用完时重开；原本为空时不重开。
     */
    public static Pool excludeShown(List<Dish> menu, List<String> ids) {
        if (menu == null || menu.isEmpty()) {
            return new Pool(new ArrayList<Dish>(), false);
        }

        Set<String> shown = new HashSet<String>();
        if (ids != null) {
            shown.addAll(ids);
        }

        List<Dish> remaining = new ArrayList<Dish>();
        for (Dish dish : menu) {
            if (dish != null && !shown.contains(dish.getId())) {
                remaining.add(dish);
            }
        }
        if (remaining.isEmpty()) {
            return new Pool(new ArrayList<Dish>(menu), true);
        }
        return new Pool(remaining, false);
    }

    /**
     * 按品类筛出同类店，保持店铺列表原有顺序。
     */
    public static List<Place> sameCategory(Dish dish, List<Place> places) {
        List<Place> result = new ArrayList<Place>();
        if (dish == null || places == null) {
            return result;
        }
        for (Place place : places) {
            if (place != null && dish.getCategory() != null
                    && dish.getCategory().equals(place.getCategory())) {
                result.add(place);
            }
        }
        return result;
    }

    /**
     * 店名和地址分别去掉空白、用 Locale.ROOT 将英文字母转为小写。
     */
    public static List<String> placeKey(String name, String address) {
        List<String> key = new ArrayList<String>(2);
        key.add(normalizeKey(name));
        key.add(normalizeKey(address));
        return key;
    }

    private static String normalizeKey(String value) {
        if (value == null) {
            return "";
        }
        return value.replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
    }

    /**
     * 先登记库内比较键，再依次保留本批中首次出现的新店，返回原记录。
     */
    public static List<ImportRow> deduplicate(List<Place> saved, List<ImportRow> rows) {
        Set<List<String>> knownKeys = new HashSet<List<String>>();
        if (saved != null) {
            for (Place place : saved) {
                if (place != null) {
                    knownKeys.add(placeKey(place.getName(), place.getAddress()));
                }
            }
        }

        List<ImportRow> result = new ArrayList<ImportRow>();
        if (rows != null) {
            for (ImportRow row : rows) {
                if (row == null || row.getPlace() == null) {
                    continue;
                }
                PlaceInput place = row.getPlace();
                List<String> key = placeKey(place.getName(), place.getAddress());
                if (knownKeys.add(key)) {
                    result.add(row);
                }
            }
        }
        return result;
    }

    /**
     * 按出现次数从高到低取前 limit 项；次数相同时保留首次出现的顺序。
     */
    private static List<String> mostCommon(Map<String, Integer> counts, int limit) {
        List<Map.Entry<String, Integer>> entries =
            new ArrayList<Map.Entry<String, Integer>>(counts.entrySet());
        entries.sort((a, b) -> Integer.compare(b.getValue(), a.getValue()));

        List<String> result = new ArrayList<String>();
        for (Map.Entry<String, Integer> entry : entries) {
            if (result.size() == limit) {
                break;
            }
            result.add(entry.getKey());
        }
        return result;
    }
}
