/*
 * This file is licensed under the MIT License, part of Roughly Enough Items.
 * Copyright (c) 2018, 2019, 2020, 2021, 2022, 2023 shedaniel
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 */

package dev.gideonwhite1029.horizon.protocol.rei.transfer;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntList;
import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import org.jetbrains.annotations.Nullable;

import java.util.BitSet;
import java.util.List;
import java.util.Set;
import java.util.function.BiConsumer;

/**
 * Bipartite matching finder used to match recipe ingredients against available item counts.
 * The matching is adjusted with augmenting paths so that one item stack is not assigned to
 * multiple ingredient slots.
 */
public class RecipeFinder<T, I extends RecipeFinder.Ingredient<T>> {
    private final Reference2IntOpenHashMap<T> amounts = new Reference2IntOpenHashMap<>();

    public boolean contains(final T item) {
        return this.amounts.getInt(item) > 0;
    }

    boolean containsAtLeast(final T item, final int requiredAmount) {
        return this.amounts.getInt(item) >= requiredAmount;
    }

    public void take(final T item, final int amount) {
        final int remaining = this.amounts.addTo(item, -amount);
        if (remaining < amount) {
            throw new IllegalStateException("Took " + amount + " items, but only had " + remaining);
        }
    }

    public void put(final T item, final int amount) {
        this.amounts.addTo(item, amount);
    }

    public boolean findRecipe(final List<I> ingredients, final int maxCrafts, @Nullable final BiConsumer<T, I> output) {
        return new Filter(ingredients).tryPick(maxCrafts, output);
    }

    public int countRecipeCrafts(final List<I> ingredients, final int maxCrafts, @Nullable final BiConsumer<T, I> output) {
        return new Filter(ingredients).tryPickAll(maxCrafts, output);
    }

    public void clear() {
        this.amounts.clear();
    }

    class Filter {
        private final List<I> ingredients;
        private final int ingredientCount;
        private final List<T> items;
        private final int itemCount;
        private final BitSet data;
        private final IntList path = new IntArrayList();

        public Filter(final List<I> list) {
            this.ingredients = list;
            this.ingredientCount = this.ingredients.size();
            this.items = this.getUniqueAvailableIngredientItems();
            this.itemCount = this.items.size();
            this.data = new BitSet(this.visitedIngredientCount() + this.visitedItemCount() + this.satisfiedCount() + this.connectionCount() + this.residualCount());
            this.setInitialConnections();
        }

        private void setInitialConnections() {
            for (int ingredientIndex = 0; ingredientIndex < this.ingredientCount; ingredientIndex++) {
                final List<T> available = this.ingredients.get(ingredientIndex).elements();

                for (int itemIndex = 0; itemIndex < this.itemCount; itemIndex++) {
                    if (available.contains(this.items.get(itemIndex))) {
                        this.setConnection(itemIndex, ingredientIndex);
                    }
                }
            }
        }

        public boolean tryPick(final int maxCrafts, @Nullable final BiConsumer<T, I> output) {
            if (maxCrafts <= 0) {
                return true;
            }
            int satisfiedIngredients = 0;

            while (true) {
                final IntList path = this.tryAssigningNewItem(maxCrafts);
                if (path == null) {
                    final boolean allSatisfied = satisfiedIngredients == this.ingredientCount;
                    final boolean emitOutput = allSatisfied && output != null;
                    this.clearAllVisited();
                    this.clearSatisfied();

                    for (int ingredientIndex = 0; ingredientIndex < this.ingredientCount; ingredientIndex++) {
                        for (int itemIndex = 0; itemIndex < this.itemCount; itemIndex++) {
                            if (this.isAssigned(itemIndex, ingredientIndex)) {
                                this.unassign(itemIndex, ingredientIndex);
                                put(this.items.get(itemIndex), maxCrafts);
                                if (emitOutput) {
                                    output.accept(this.items.get(itemIndex), this.ingredients.get(ingredientIndex));
                                }
                                break;
                            }
                        }
                    }

                    assert this.data.get(this.residualOffset(), this.residualOffset() + this.residualCount()).isEmpty();

                    return allSatisfied;
                }

                final int firstItem = path.getInt(0);
                take(this.items.get(firstItem), maxCrafts);
                final int lastIngredient = path.getInt(path.size() - 1);
                this.setSatisfied(lastIngredient);
                satisfiedIngredients++;

                for (int pathIndex = 0; pathIndex < path.size() - 1; pathIndex++) {
                    if (isPathIndexItem(pathIndex)) {
                        final int itemIndex = path.getInt(pathIndex);
                        final int ingredientIndex = path.getInt(pathIndex + 1);
                        this.assign(itemIndex, ingredientIndex);
                    } else {
                        final int itemIndex = path.getInt(pathIndex + 1);
                        final int ingredientIndex = path.getInt(pathIndex);
                        this.unassign(itemIndex, ingredientIndex);
                    }
                }
            }
        }

        private static boolean isPathIndexItem(int i) {
            return (i & 1) == 0;
        }

        private List<T> getUniqueAvailableIngredientItems() {
            Set<T> set = new ReferenceOpenHashSet<>();

            for (Ingredient<T> ingredient : this.ingredients) {
                set.addAll(ingredient.elements());
            }

            set.removeIf(object -> !contains(object));
            return List.copyOf(set);
        }

        @Nullable
        private IntList tryAssigningNewItem(final int maxCrafts) {
            this.clearAllVisited();

            for (int itemIndex = 0; itemIndex < this.itemCount; itemIndex++) {
                if (containsAtLeast(this.items.get(itemIndex), maxCrafts)) {
                    final IntList path = this.findNewItemAssignmentPath(itemIndex);
                    if (path != null) {
                        return path;
                    }
                }
            }

            return null;
        }

        @Nullable
        private IntList findNewItemAssignmentPath(final int startItem) {
            this.path.clear();
            this.visitItem(startItem);
            this.path.add(startItem);

            while (!this.path.isEmpty()) {
                final int pathLength = this.path.size();
                final int current = this.path.getInt(pathLength - 1);
                if (isPathIndexItem(pathLength - 1)) {
                    for (int ingredientIndex = 0; ingredientIndex < this.ingredientCount; ingredientIndex++) {
                        if (!this.hasVisitedIngredient(ingredientIndex)
                            && this.hasConnection(current, ingredientIndex)
                            && !this.isAssigned(current, ingredientIndex)) {
                            this.visitIngredient(ingredientIndex);
                            this.path.add(ingredientIndex);
                            break;
                        }
                    }
                } else {
                    if (!this.isSatisfied(current)) {
                        return this.path;
                    }

                    for (int itemIndex = 0; itemIndex < this.itemCount; itemIndex++) {
                        if (!this.hasVisitedItem(itemIndex) && this.isAssigned(itemIndex, current)) {
                            assert this.hasConnection(itemIndex, current);

                            this.visitItem(itemIndex);
                            this.path.add(itemIndex);
                            break;
                        }
                    }
                }

                final int newLength = this.path.size();
                if (newLength == pathLength) {
                    this.path.removeInt(newLength - 1);
                }
            }

            return null;
        }

        private int visitedIngredientOffset() {
            return 0;
        }

        private int visitedIngredientCount() {
            return this.ingredientCount;
        }

        private int visitedItemOffset() {
            return this.visitedIngredientOffset() + this.visitedIngredientCount();
        }

        private int visitedItemCount() {
            return this.itemCount;
        }

        private int satisfiedOffset() {
            return this.visitedItemOffset() + this.visitedItemCount();
        }

        private int satisfiedCount() {
            return this.ingredientCount;
        }

        private int connectionOffset() {
            return this.satisfiedOffset() + this.satisfiedCount();
        }

        private int connectionCount() {
            return this.ingredientCount * this.itemCount;
        }

        private int residualOffset() {
            return this.connectionOffset() + this.connectionCount();
        }

        private int residualCount() {
            return this.ingredientCount * this.itemCount;
        }

        private boolean isSatisfied(int i) {
            return this.data.get(this.getSatisfiedIndex(i));
        }

        private void setSatisfied(int i) {
            this.data.set(this.getSatisfiedIndex(i));
        }

        private int getSatisfiedIndex(int i) {
            assert i >= 0 && i < this.ingredientCount;

            return this.satisfiedOffset() + i;
        }

        private void clearSatisfied() {
            this.clearRange(this.satisfiedOffset(), this.satisfiedCount());
        }

        private void setConnection(int i, int j) {
            this.data.set(this.getConnectionIndex(i, j));
        }

        private boolean hasConnection(int i, int j) {
            return this.data.get(this.getConnectionIndex(i, j));
        }

        private int getConnectionIndex(int i, int j) {
            assert i >= 0 && i < this.itemCount;

            assert j >= 0 && j < this.ingredientCount;

            return this.connectionOffset() + i * this.ingredientCount + j;
        }

        private boolean isAssigned(int i, int j) {
            return this.data.get(this.getResidualIndex(i, j));
        }

        private void assign(int i, int j) {
            int k = this.getResidualIndex(i, j);

            assert !this.data.get(k);

            this.data.set(k);
        }

        private void unassign(int i, int j) {
            int k = this.getResidualIndex(i, j);

            assert this.data.get(k);

            this.data.clear(k);
        }

        private int getResidualIndex(int i, int j) {
            assert i >= 0 && i < this.itemCount;

            assert j >= 0 && j < this.ingredientCount;

            return this.residualOffset() + i * this.ingredientCount + j;
        }

        private void visitIngredient(int i) {
            this.data.set(this.getVisitedIngredientIndex(i));
        }

        private boolean hasVisitedIngredient(int i) {
            return this.data.get(this.getVisitedIngredientIndex(i));
        }

        private int getVisitedIngredientIndex(int i) {
            assert i >= 0 && i < this.ingredientCount;

            return this.visitedIngredientOffset() + i;
        }

        private void visitItem(int i) {
            this.data.set(this.getVisitedItemIndex(i));
        }

        private boolean hasVisitedItem(int i) {
            return this.data.get(this.getVisitedItemIndex(i));
        }

        private int getVisitedItemIndex(int i) {
            assert i >= 0 && i < this.itemCount;

            return this.visitedItemOffset() + i;
        }

        private void clearAllVisited() {
            this.clearRange(this.visitedIngredientOffset(), this.visitedIngredientCount());
            this.clearRange(this.visitedItemOffset(), this.visitedItemCount());
        }

        private void clearRange(int i, int j) {
            this.data.clear(i, i + j);
        }

        public int tryPickAll(final int maxCrafts, @Nullable final BiConsumer<T, I> output) {
            if (maxCrafts <= 0) {
                return 0;
            }
            int lower = 0;
            final int cappedMaxCrafts = maxCrafts == Integer.MAX_VALUE ? Integer.MAX_VALUE - 1 : maxCrafts;
            final int minIngredientCount = this.getMinIngredientCount();
            final int upperBound = Math.min(cappedMaxCrafts, minIngredientCount);
            int upper = upperBound + 1;

            while (true) {
                final int mid = lower + (upper - lower) / 2;
                if (this.tryPick(mid, null)) {
                    if (upper - lower <= 1) {
                        if (mid > 0) {
                            this.tryPick(mid, output);
                        }

                        return mid;
                    }

                    lower = mid;
                } else {
                    upper = mid;
                }
            }
        }

        private int getMinIngredientCount() {
            int minAvailable = Integer.MAX_VALUE;

            for (final Ingredient<T> ingredient : this.ingredients) {
                int maxForIngredient = 0;

                for (final T item : ingredient.elements()) {
                    maxForIngredient = Math.max(maxForIngredient, amounts.getInt(item));
                }

                minAvailable = Math.min(minAvailable, maxForIngredient);
            }

            return minAvailable;
        }
    }

    public interface Ingredient<T> {
        List<T> elements();
    }
}