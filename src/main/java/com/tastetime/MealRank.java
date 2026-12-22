package com.tastetime;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

public class MealRank{
    List<Pick> pickTopThree( List<Pick> candidates,boolean simple){
        if(simple){
            Collections.sort(List, new Comparator<String>() {
                @Override
                public int compare(Pick a, Pick b) {
                    return a.dish.price == b.dish.price ? a.dish.id.compareTo(b.dish.id) : b.dish.price - a.dish.price;
                }
            });
        }else{

            
            Collections.sort(List, new Comparator<String>() {
                @Override
                public int compare(Pick a, Pick b) {
                    return a.dish.price == b.dish.price ? a.dish.id.compareTo(b.dish.id) : b.dish.price - a.dish.price;
                }
            });
        }
    }
}