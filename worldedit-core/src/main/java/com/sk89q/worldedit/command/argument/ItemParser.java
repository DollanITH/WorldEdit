/*
 * WorldEdit, a Minecraft world manipulation toolkit
 * Copyright (C) sk89q <http://www.sk89q.com>
 * Copyright (C) WorldEdit team and contributors
 *
 * This program is free software: you can redistribute it and/or modify it
 * under the terms of the GNU Lesser General Public License as published by the
 * Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or
 * FITNESS FOR A PARTICULAR PURPOSE. See the GNU Lesser General Public License
 * for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */

package com.sk89q.worldedit.command.argument;

import com.sk89q.minecraft.util.commands.CommandException;
import com.sk89q.minecraft.util.commands.CommandLocals;
import com.sk89q.worldedit.LocalSession;
import com.sk89q.worldedit.WorldEdit;
import com.sk89q.worldedit.blocks.BaseItem;
import com.sk89q.worldedit.util.command.composition.SimpleCommand;
import com.sk89q.worldedit.entity.Entity;
import com.sk89q.worldedit.extension.input.InputParseException;
import com.sk89q.worldedit.extension.input.NoMatchException;
import com.sk89q.worldedit.extension.input.ParserContext;
import com.sk89q.worldedit.extension.platform.Actor;
import com.sk89q.worldedit.extent.Extent;
import com.sk89q.worldedit.util.command.argument.CommandArgs;
import com.sk89q.worldedit.util.command.argument.MissingArgumentException;
import com.sk89q.worldedit.world.World;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class ItemParser extends SimpleCommand<BaseItem> {

    private final StringParser stringParser;

    public ItemParser(String name) {
        this(name, null);
    }

    public ItemParser(String name, final String defaultSuggestion) {
        stringParser = addParameter(new StringParser(name, "The item name", defaultSuggestion) {
            @Override
            public List<String> getSuggestions(CommandArgs args, CommandLocals locals) throws MissingArgumentException {
                String prefix = args.next();
                List<String> suggestions = Collections.emptyList();
                Actor actor = locals.get(Actor.class);
                if (actor instanceof Entity) {
                    Extent extent = ((Entity) actor).getExtent();
                    if (extent instanceof World) {
                        suggestions = ((World) extent).getItemIdSuggestions(prefix);
                    }
                }

                if (prefix.isEmpty() && defaultSuggestion != null && !suggestions.contains(defaultSuggestion)) {
                    suggestions = new ArrayList<String>(suggestions);
                    suggestions.add(0, defaultSuggestion);
                }
                return suggestions;
            }
        });
    }

    @Override
    public BaseItem call(CommandArgs args, CommandLocals locals) throws CommandException {
        String itemString = stringParser.call(args, locals);

        Actor actor = locals.get(Actor.class);
        LocalSession session = WorldEdit.getInstance().getSessionManager().get(actor);

        ParserContext parserContext = new ParserContext();
        parserContext.setActor(actor);
        if (actor instanceof Entity) {
            Extent extent = ((Entity) actor).getExtent();
            if (extent instanceof World) {
                parserContext.setWorld((World) extent);
            }
        }
        parserContext.setSession(session);

        try {
            return WorldEdit.getInstance().getItemFactory().parseFromInput(itemString, parserContext);
        } catch (NoMatchException e) {
            throw new CommandException(e.getMessage(), e);
        } catch (InputParseException e) {
            throw new CommandException(e.getMessage(), e);
        }
    }

    @Override
    public String getDescription() {
        return "Match an item";
    }

    @Override
    protected boolean testPermission0(CommandLocals locals) {
        return true;
    }

}
