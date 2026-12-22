package com.tastetime;
//import MealStore.java;
import java.util.List;
import java.util.ArrayList;
import java.util.LinkedList;

public class MealScore {
    public static List<Dish> filterByBudget(List<Dish> menu,int budget){
        List<Dish> res=new ArrayList<Dish>();
        for(Dish now:menu){
            if(now.getPrice()<=budget) {
                res.add(now);
            }
        }
        return res;
    }



}
