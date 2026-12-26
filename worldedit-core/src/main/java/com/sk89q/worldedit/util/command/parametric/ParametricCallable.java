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

package com.sk89q.worldedit.util.command.parametric;

import com.google.common.primitives.Chars;
import com.sk89q.minecraft.util.commands.*;
import com.sk89q.worldedit.util.command.*;
import com.sk89q.worldedit.util.command.binding.Switch;

import java.lang.annotation.Annotation;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Type;
import java.util.*;

/**
 * The implementation of a {@link CommandCallable} for the {@link ParametricBuilder}.
 */
class ParametricCallable implements CommandCallable {

    private final ParametricBuilder builder;
    private final Object object;
    private final Method method;
    private final ParameterData[] parameters;
    private final Set<Character> valueFlags = new HashSet<Character>();
    private final boolean anyFlags;
    private final Set<Character> legacyFlags = new HashSet<Character>();
    private final SimpleDescription description = new SimpleDescription();
    private final CommandPermissions commandPermissions;
    private final String usage;
    private com.sk89q.worldedit.world.snapshot.SnapshotRepository snapshotSuggestionRepository;
    private String snapshotSuggestionWorld;
    private long snapshotSuggestionCacheTime;
    private List<String> snapshotSuggestionNames = Collections.emptyList();

    /**
     * Create a new instance.
     * 
     * @param builder the parametric builder
     * @param object the object to invoke on
     * @param method the method to invoke
     * @param definition the command definition annotation
     * @throws ParametricException thrown on an error
     */
    ParametricCallable(ParametricBuilder builder, Object object, Method method, Command definition) throws ParametricException {
        this.builder = builder;
        this.object = object;
        this.method = method;
        this.usage = definition.usage();
        
        Annotation[][] annotations = method.getParameterAnnotations();
        String[] names = builder.getParanamer().lookupParameterNames(method, false);
        Type[] types = method.getGenericParameterTypes();
        parameters = new ParameterData[types.length];
        List<Parameter> userParameters = new ArrayList<Parameter>();
        
        // This helps keep tracks of @Nullables that appear in the middle of a list
        // of parameters
        int numOptional = 0;
        
        // Set permission hint
        CommandPermissions permHint = method.getAnnotation(CommandPermissions.class);
        if (permHint != null) {
            description.setPermissions(Arrays.asList(permHint.value()));
        }

        // Go through each parameter
        for (int i = 0; i < types.length; i++) {
            Type type = types[i];
            
            ParameterData parameter = new ParameterData();
            parameter.setType(type);
            parameter.setModifiers(annotations[i]);

            // Search for annotations
            for (Annotation annotation : annotations[i]) {
                if (annotation instanceof Switch) {
                    parameter.setFlag(((Switch) annotation).value(), type != boolean.class);
                } else if (annotation instanceof Optional) {
                    parameter.setOptional(true);
                    String[] value = ((Optional) annotation).value();
                    if (value.length > 0) {
                        parameter.setDefaultValue(value);
                    }
                // Special annotation bindings
                } else if (parameter.getBinding() == null) {
                    parameter.setBinding(builder.getBindings().get(annotation.annotationType()));
                    parameter.setClassifier(annotation);
                }
            }

            parameter.setName(names.length > 0 ? names[i] : generateName(type, parameter.getClassifier(), i));

            // Track all value flags
            if (parameter.isValueFlag()) {
                valueFlags.add(parameter.getFlag());
            }

            // No special @annotation binding... let's check for the type
            if (parameter.getBinding() == null) {
                parameter.setBinding(builder.getBindings().get(type));

                // Don't know how to parse for this type of value
                if (parameter.getBinding() == null) {
                    throw new ParametricException("Don't know how to handle the parameter type '" + type + "' in\n" + method.toGenericString());
                }
            }
            
            // Do some validation of this parameter
            parameter.validate(method, i + 1);
            
            // Keep track of optional parameters
            if (parameter.isOptional() && parameter.getFlag() == null) {
                numOptional++;
            } else {
                if (numOptional > 0 && parameter.isNonFlagConsumer()) {
                    if (parameter.getConsumedCount() < 0) {
                        throw new ParametricException(
                                "Found an parameter using the binding " + 
                                parameter.getBinding().getClass().getCanonicalName() + 
                                "\nthat does not know how many arguments it consumes, but " +
                                "it follows an optional parameter\nMethod: " +
                                method.toGenericString());
                    }
                }
            }
            
            parameters[i] = parameter;
            
            // Make a list of "real" parameters
            if (parameter.isUserInput()) {
                userParameters.add(parameter);
            }
        }

        // Gather legacy flags
        anyFlags = definition.anyFlags();
        legacyFlags.addAll(Chars.asList(definition.flags().toCharArray()));

        // Finish description
        description.setDescription(!definition.desc().isEmpty() ? definition.desc() : null);
        description.setHelp(!definition.help().isEmpty() ? definition.help() : null);
        description.overrideUsage(!definition.usage().isEmpty() ? definition.usage() : null);

        for (InvokeListener listener : builder.getInvokeListeners()) {
            listener.updateDescription(object, method, parameters, description);
        }
        
        // Set parameters
        description.setParameters(userParameters);

        // Get permissions annotation
        commandPermissions = method.getAnnotation(CommandPermissions.class);
    }

    @Override
    public Object call(String stringArguments, CommandLocals locals, String[] parentCommands) throws CommandException {
        // Test permission
        if (!testPermission(locals)) {
            throw new CommandPermissionsException();
        }

        String calledCommand = parentCommands.length > 0 ? parentCommands[parentCommands.length - 1] : "_";
        String[] split = CommandContext.split(calledCommand + " " + stringArguments);
        CommandContext context = new CommandContext(split, getValueFlags(), false, locals);

        // Provide help if -? is specified
        if (context.hasFlag('?')) {
            throw new InvalidUsageException(null, this, true);
        }

        Object[] args = new Object[parameters.length];
        ContextArgumentStack arguments = new ContextArgumentStack(context);
        ParameterData parameter = null;

        try {
            // preProcess handlers
            List<InvokeHandler> handlers = new ArrayList<InvokeHandler>();
            for (InvokeListener listener : builder.getInvokeListeners()) {
                InvokeHandler handler = listener.createInvokeHandler();
                handlers.add(handler);
                handler.preProcess(object, method, parameters, context);
            }

            // Collect parameters
            for (int i = 0; i < parameters.length; i++) {
                parameter = parameters[i];

                if (mayConsumeArguments(i, arguments)) {
                    // Parse the user input into a method argument
                    ArgumentStack usedArguments = getScopedContext(parameter, arguments);

                    try {
                        args[i] = parameter.getBinding().bind(parameter, usedArguments, false);
                    } catch (MissingParameterException e) {
                        // Not optional? Then we can't execute this command
                        if (!parameter.isOptional()) {
                            throw e;
                        }

                        args[i] = getDefaultValue(i, arguments);
                    }
                } else {
                    args[i] = getDefaultValue(i, arguments);
                }
            }

            // Check for unused arguments
            checkUnconsumed(arguments);

            // preInvoke handlers
            for (InvokeHandler handler : handlers) {
                handler.preInvoke(object, method, parameters, args, context);
            }

            // Execute!
            method.invoke(object, args);

            // postInvoke handlers
            for (InvokeHandler handler : handlers) {
                handler.postInvoke(handler, method, parameters, args, context);
            }
        } catch (MissingParameterException e) {
            throw new InvalidUsageException("Too few parameters!", this);
        } catch (UnconsumedParameterException e) {
            throw new InvalidUsageException("Too many parameters! Unused parameters: " + e.getUnconsumed(), this);
        } catch (ParameterException e) {
            assert parameter != null;
            String name = parameter.getName();

            throw new InvalidUsageException("For parameter '" + name + "': " + e.getMessage(), this);
        } catch (InvocationTargetException e) {
            if (e.getCause() instanceof CommandException) {
                throw (CommandException) e.getCause();
            }
            throw new WrappedCommandException(e);
        } catch (Throwable t) {
            throw new WrappedCommandException(t);
        }

        return true;
    }

    @Override
    public List<String> getSuggestions(String arguments, CommandLocals locals) throws CommandException {
        List<String> suggestions = new ArrayList<String>();
        CommandContext context;
        try {
            context = new CommandContext(CommandContext.split("_ " + arguments), valueFlags, true, locals);
        } catch (CommandException e) {
            return getDefaultSuggestions(arguments, locals);
        }

        SuggestionContext suggestionContext = context.getSuggestionContext();
        if (suggestionContext.forFlag()) {
            Character flag = suggestionContext.getFlag();
            for (ParameterData parameter : parameters) {
                if (parameter.isValueFlag() && flag.equals(parameter.getFlag())) {
                    addSuggestions(suggestions, parameter.getBinding().getSuggestions(
                            parameter, context.getFlag(flag, ""), locals));
                    break;
                }
            }
            return suggestions.isEmpty() ? getDefaultSuggestions(arguments, locals) : suggestions;
        }

        int argumentIndex;
        String prefix;
        if (suggestionContext.forLastValue() && context.argsLength() > 0) {
            argumentIndex = context.argsLength() - 1;
            prefix = context.getString(argumentIndex);
        } else {
            argumentIndex = context.argsLength();
            prefix = "";
        }

        ParameterData parameter = getParameterForArgument(context, argumentIndex);
        if (parameter != null) {
            addSuggestions(suggestions, parameter.getBinding().getSuggestions(parameter, prefix, locals));
        }

        boolean[] handledUsageArgument = new boolean[1];
        if (suggestions.isEmpty()) {
            addSuggestions(suggestions, getUsageSuggestions(context, argumentIndex, prefix, locals, handledUsageArgument));
        }
        return suggestions.isEmpty() && !handledUsageArgument[0]
                ? getDefaultSuggestions(arguments, locals) : suggestions;
    }

    private List<String> getDefaultSuggestions(String arguments, CommandLocals locals) throws CommandException {
        return builder.getDefaultCompleter().getSuggestions(arguments, locals);
    }

    private ParameterData getParameterForArgument(CommandContext context, int argumentIndex) {
        ContextArgumentStack scoped = new ContextArgumentStack(context);
        for (int i = 0; i < parameters.length; i++) {
            ParameterData parameter = parameters[i];
            if (parameter.getFlag() != null
                    || parameter.getBinding().getBehavior(parameter) == BindingBehavior.PROVIDES) {
                continue;
            }

            int start = scoped.position();
            if (!mayConsumeArgumentForSuggestions(i, context, scoped)) {
                continue;
            }

            int consumed = parameter.getConsumedCount();
            if (consumed < 0) {
                return argumentIndex == start ? parameter : null;
            }
            if (argumentIndex >= start && argumentIndex < start + consumed) {
                return parameter;
            }

            for (int j = 0; j < consumed; j++) {
                try {
                    scoped.next();
                } catch (ParameterException e) {
                    return null;
                }
            }
        }
        return null;
    }

    private boolean mayConsumeArgumentForSuggestions(int index, CommandContext context,
                                                       ContextArgumentStack scoped) {
        ParameterData parameter = parameters[index];
        if (!parameter.isOptional()) {
            return true;
        }

        int numberFree = context.argsLength() - scoped.position();
        if (context.getSuggestionContext().forHangingValue()) {
            // The current, empty argument is not included in argsLength yet.
            numberFree++;
        }
        for (int i = index; i < parameters.length; i++) {
            ParameterData later = parameters[i];
            if (later.getFlag() == null
                    && later.getBinding().getBehavior(later) != BindingBehavior.PROVIDES
                    && !later.isOptional()) {
                numberFree -= later.getConsumedCount();
            }
        }
        return numberFree >= 1;
    }

    private List<String> getUsageSuggestions(CommandContext context, int argumentIndex,
                                             String prefix, CommandLocals locals,
                                             boolean[] handled) throws CommandException {
        if (usage.isEmpty()) {
            return Collections.emptyList();
        }

        List<String> usageArguments = splitUsageArguments(usage);
        if (usageArguments.isEmpty()) {
            return Collections.emptyList();
        }
        if (argumentIndex < 0 || argumentIndex >= usageArguments.size()) {
            if (argumentIndex >= usageArguments.size()) {
                java.util.regex.Matcher lastArgumentMatcher = java.util.regex.Pattern
                        .compile("<([^>]+)>|\\[([^\\[\\]]+)\\]")
                        .matcher(usageArguments.get(usageArguments.size() - 1));
                if (lastArgumentMatcher.find()) {
                    String lastArgumentName = lastArgumentMatcher.group(1) != null
                            ? lastArgumentMatcher.group(1) : lastArgumentMatcher.group(2);
                    lastArgumentName = lastArgumentName.replace("<", "").replace(">", "")
                            .trim().toLowerCase(Locale.ROOT);
                    handled[0] = true;
                    if (lastArgumentName.equals("command")) {
                        return getCommandSuggestions(context, argumentIndex, prefix, locals);
                    }
                }
                handled[0] = true;
            }
            return Collections.emptyList();
        }

        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile("<([^>]+)>|\\[([^\\[\\]]+)\\]")
                .matcher(usageArguments.get(argumentIndex));
        if (!matcher.find()) {
            return Collections.emptyList();
        }

        String argumentName = matcher.group(1) != null ? matcher.group(1) : matcher.group(2);
        argumentName = argumentName.replace("<", "").replace(">", "").trim().toLowerCase(Locale.ROOT);
        handled[0] = true;
        if (argumentName.contains("|")) {
            List<String> choices = new ArrayList<String>();
            for (String choice : argumentName.split("\\|")) {
                choice = choice.trim();
                if (choice.regionMatches(true, 0, prefix, 0, prefix.length())) {
                    choices.add(choice);
                }
            }
            if (method.getName().equals("select") && argumentIndex == 0) {
                addMatchingSuggestions(choices, Arrays.asList("hull", "polyhedron"), prefix);
            }
            return choices;
        }

        if (isBlockArgument(argumentName) && !isBlockDistanceArgument(argumentName)) {
            Binding binding = builder.getBindings().get(com.sk89q.worldedit.function.pattern.Pattern.class);
            if (binding == null) {
                return Collections.emptyList();
            }
            ParameterData blockParameter = new ParameterData();
            blockParameter.setType(com.sk89q.worldedit.function.pattern.Pattern.class);
            return binding.getSuggestions(blockParameter, prefix, locals);
        }

        if (isDirectionArgument(argumentName)
                || ((method.getName().equals("expand") || method.getName().equals("contract"))
                && argumentIndex == 1 && argumentName.equals("reverse-amount"))) {
            return getDirectionSuggestions(prefix);
        }

        if (method.getName().equals("expand") && argumentIndex == 0) {
            List<String> suggestions = new ArrayList<String>();
            addMatchingSuggestions(suggestions, Arrays.asList("vert", "vertical"), prefix);
            return suggestions;
        }

        if (method.getName().equals("remove") && argumentName.equals("type")) {
            return getEntityRemovalSuggestions(prefix);
        }

        if (argumentName.equals("player")) {
            return getDefaultSuggestions(prefix, locals);
        }

        if (argumentName.equals("snapshot")) {
            return getSnapshotSuggestions(prefix, locals);
        }

        if (argumentName.equals("index") && method.getName().equals("sel")) {
            return getSnapshotIndexSuggestions(prefix, locals);
        }

        if (argumentName.equals("timezone")) {
            return getTimeZoneSuggestions(prefix);
        }

        if (argumentName.equals("command")) {
            return getCommandSuggestions(context, argumentIndex, prefix, locals);
        }

        if (argumentName.equals("format")) {
            List<String> suggestions = getClipboardFormatSuggestions(prefix);
            if (argumentIndex == 0 && method.getDeclaringClass().getSimpleName().equals("SchematicCommands")
                    && (method.getName().equals("load") || method.getName().equals("save"))) {
                addSuggestions(suggestions, getConfiguredFileSuggestions(prefix, locals));
            }
            return suggestions;
        }

        if (argumentName.equals("filename")) {
            String className = method.getDeclaringClass().getSimpleName();
            if (className.equals("SchematicCommands") || className.equals("ScriptingCommands")) {
                return getConfiguredFileSuggestions(prefix, locals);
            }
        }

        if (isTreeArgument(argumentName)) {
            Binding binding = builder.getBindings().get(com.sk89q.worldedit.util.TreeGenerator.TreeType.class);
            if (binding == null) {
                return Collections.emptyList();
            }
            ParameterData treeParameter = new ParameterData();
            treeParameter.setType(com.sk89q.worldedit.util.TreeGenerator.TreeType.class);
            return binding.getSuggestions(treeParameter, prefix, locals);
        }

        return Collections.emptyList();
    }

    private boolean isBlockDistanceArgument(String argumentName) {
        return argumentName.equals("block") && method.getName().equals("up")
                && method.getDeclaringClass().getSimpleName().equals("NavigationCommands");
    }

    private static List<String> splitUsageArguments(String usage) {
        List<String> arguments = new ArrayList<String>();
        Deque<Integer> squareBracketStarts = new ArrayDeque<Integer>();
        StringBuilder argument = new StringBuilder();
        boolean insideAngleBrackets = false;
        for (int i = 0; i < usage.length(); i++) {
            char current = usage.charAt(i);
            if (current == '<') {
                insideAngleBrackets = true;
            } else if (current == '>') {
                insideAngleBrackets = false;
            } else if (current == '[') {
                squareBracketStarts.addLast(i);
            }

            boolean splitAtWhitespace = Character.isWhitespace(current) && !insideAngleBrackets
                    && (squareBracketStarts.isEmpty()
                    || squareGroupContainsAngleArgument(usage, squareBracketStarts.peekLast()));
            if (splitAtWhitespace) {
                if (argument.length() > 0) {
                    arguments.add(argument.toString());
                    argument.setLength(0);
                }
            } else {
                argument.append(current);
            }

            if (current == ']') {
                if (!squareBracketStarts.isEmpty()) {
                    squareBracketStarts.removeLast();
                }
            }
        }
        if (argument.length() > 0) {
            arguments.add(argument.toString());
        }
        return arguments;
    }

    private static boolean squareGroupContainsAngleArgument(String usage, int openBracket) {
        int depth = 0;
        for (int i = openBracket; i < usage.length(); i++) {
            char current = usage.charAt(i);
            if (current == '[') {
                depth++;
            } else if (current == ']' && --depth == 0) {
                return usage.substring(openBracket, i).indexOf('<') >= 0;
            }
        }
        return false;
    }

    private boolean isTreeArgument(String argumentName) {
        return argumentName.contains("tree") || (argumentName.equals("type") && method.getName().equals("tree"));
    }

    private static boolean isDirectionArgument(String argumentName) {
        return argumentName.equals("direction") || argumentName.contains("direction");
    }

    private static List<String> getDirectionSuggestions(String prefix) {
        List<String> directions = Arrays.asList("west", "east", "south", "north", "up", "down",
                "me", "forward", "back", "left", "right");
        List<String> suggestions = new ArrayList<String>();
        int lastComma = prefix.lastIndexOf(',');
        String completed = lastComma >= 0 ? prefix.substring(0, lastComma + 1) : "";
        String current = lastComma >= 0 ? prefix.substring(lastComma + 1) : prefix;
        for (String direction : directions) {
            if (direction.startsWith(current.toLowerCase(Locale.ROOT))) {
                suggestions.add(completed + direction);
            }
        }
        return suggestions;
    }

    private static List<String> getEntityRemovalSuggestions(String prefix) {
        List<String> types = Arrays.asList("all", "projectiles", "items", "fallingblocks", "paintings",
                "itemframes", "boats", "minecarts", "tnt", "xp");
        List<String> suggestions = new ArrayList<String>();
        addMatchingSuggestions(suggestions, types, prefix);
        return suggestions;
    }

    private static void addMatchingSuggestions(List<String> suggestions, Iterable<String> candidates, String prefix) {
        for (String candidate : candidates) {
            if (candidate.regionMatches(true, 0, prefix, 0, prefix.length()) && !suggestions.contains(candidate)) {
                suggestions.add(candidate);
            }
        }
    }

    private static List<String> getClipboardFormatSuggestions(String prefix) {
        Set<String> formats = new TreeSet<String>();
        for (com.sk89q.worldedit.extent.clipboard.io.ClipboardFormat format
                : com.sk89q.worldedit.extent.clipboard.io.ClipboardFormat.values()) {
            formats.addAll(format.getAliases());
        }
        List<String> suggestions = new ArrayList<String>();
        for (String format : formats) {
            if (format.startsWith(prefix.toLowerCase(Locale.ROOT))) {
                suggestions.add(format);
            }
        }
        return suggestions;
    }

    private List<String> getConfiguredFileSuggestions(String prefix, CommandLocals locals) {
        com.sk89q.worldedit.WorldEdit worldEdit = com.sk89q.worldedit.WorldEdit.getInstance();
        String className = method.getDeclaringClass().getSimpleName();
        String directory;
        if (className.equals("SchematicCommands")) {
            directory = worldEdit.getConfiguration().saveDir;
        } else if (className.equals("ScriptingCommands")) {
            directory = worldEdit.getConfiguration().scriptsDir;
        } else {
            return Collections.emptyList();
        }

        java.io.File root = worldEdit.getWorkingDirectoryFile(directory);
        List<String> suggestions = new ArrayList<String>();
        com.sk89q.worldedit.extension.platform.Actor actor = locals.get(com.sk89q.worldedit.extension.platform.Actor.class);
        boolean isScriptCommand = className.equals("ScriptingCommands");
        if (isScriptCommand && !(actor instanceof com.sk89q.worldedit.entity.Player)) {
            return suggestions;
        }
        collectConfiguredFiles(root, root, prefix.replace('\\', '/'), suggestions,
                isScriptCommand ? (com.sk89q.worldedit.entity.Player) actor : null);
        Collections.sort(suggestions, String.CASE_INSENSITIVE_ORDER);
        return suggestions;
    }

    private static void collectConfiguredFiles(java.io.File root, java.io.File directory,
                                               String prefix, List<String> suggestions,
                                               com.sk89q.worldedit.entity.Player scriptPlayer) {
        java.io.File[] files = directory.listFiles();
        if (files == null) {
            return;
        }
        for (java.io.File file : files) {
            String path = root.toPath().relativize(file.toPath()).toString().replace('\\', '/');
            if (path.matches(".*\\s+.*")) {
                continue;
            }
            if (file.isDirectory()) {
                String childPrefix = path + "/";
                int sharedLength = Math.min(childPrefix.length(), prefix.length());
                if (prefix.isEmpty()
                        || childPrefix.regionMatches(true, 0, prefix, 0, sharedLength)
                        || prefix.regionMatches(true, 0, childPrefix, 0, sharedLength)) {
                    collectConfiguredFiles(root, file, prefix, suggestions, scriptPlayer);
                }
            } else if (path.regionMatches(true, 0, prefix, 0, prefix.length())) {
                if (scriptPlayer == null || scriptPlayer.hasPermission("worldedit.scripting.execute." + path)) {
                    suggestions.add(path);
                }
            }
        }
    }

    private static List<String> getTimeZoneSuggestions(String prefix) {
        List<String> suggestions = new ArrayList<String>();
        for (String timeZone : TimeZone.getAvailableIDs()) {
            if (timeZone.regionMatches(true, 0, prefix, 0, prefix.length())) {
                suggestions.add(timeZone);
            }
        }
        Collections.sort(suggestions, String.CASE_INSENSITIVE_ORDER);
        return suggestions;
    }

    private List<String> getSnapshotSuggestions(String prefix, CommandLocals locals) {
        List<String> suggestions = new ArrayList<String>();
        com.sk89q.worldedit.WorldEdit worldEdit = com.sk89q.worldedit.WorldEdit.getInstance();
        com.sk89q.worldedit.LocalConfiguration configuration = worldEdit.getConfiguration();
        com.sk89q.worldedit.extension.platform.Actor actor = locals.get(com.sk89q.worldedit.extension.platform.Actor.class);
        if (configuration.snapshotRepo == null || !(actor instanceof com.sk89q.worldedit.entity.Player)) {
            return suggestions;
        }

        com.sk89q.worldedit.entity.Player player = (com.sk89q.worldedit.entity.Player) actor;
        for (String name : getSnapshotNamesForSuggestions(configuration.snapshotRepo, player.getWorld().getName())) {
            if (name.regionMatches(true, 0, prefix, 0, prefix.length())) {
                suggestions.add(name);
            }
        }

        if (method.getName().equals("use") && "latest".startsWith(prefix.toLowerCase(Locale.ROOT))) {
            if (!suggestions.contains("latest")) {
                suggestions.add("latest");
            }
        }
        Collections.sort(suggestions, String.CASE_INSENSITIVE_ORDER);
        return suggestions;
    }

    private synchronized List<String> getSnapshotNamesForSuggestions(
            com.sk89q.worldedit.world.snapshot.SnapshotRepository repository, String worldName) {
        long now = System.currentTimeMillis();
        if (repository == snapshotSuggestionRepository && worldName.equals(snapshotSuggestionWorld)
                && now - snapshotSuggestionCacheTime < 5000) {
            return snapshotSuggestionNames;
        }

        List<String> names = new ArrayList<String>();
        try {
            for (com.sk89q.worldedit.world.snapshot.Snapshot snapshot : repository.getSnapshots(true, worldName)) {
                names.add(snapshot.getName());
            }
        } catch (com.sk89q.worldedit.world.storage.MissingWorldException ignored) {
            // Keep an empty suggestion list when the snapshot repository cannot be read.
        }

        snapshotSuggestionRepository = repository;
        snapshotSuggestionWorld = worldName;
        snapshotSuggestionCacheTime = now;
        snapshotSuggestionNames = Collections.unmodifiableList(names);
        return snapshotSuggestionNames;
    }

    private List<String> getSnapshotIndexSuggestions(String prefix, CommandLocals locals) {
        List<String> suggestions = new ArrayList<String>();
        com.sk89q.worldedit.WorldEdit worldEdit = com.sk89q.worldedit.WorldEdit.getInstance();
        com.sk89q.worldedit.LocalConfiguration configuration = worldEdit.getConfiguration();
        com.sk89q.worldedit.extension.platform.Actor actor = locals.get(com.sk89q.worldedit.extension.platform.Actor.class);
        if (configuration.snapshotRepo == null || !(actor instanceof com.sk89q.worldedit.entity.Player)) {
            return suggestions;
        }

        com.sk89q.worldedit.entity.Player player = (com.sk89q.worldedit.entity.Player) actor;
        int count = getSnapshotNamesForSuggestions(configuration.snapshotRepo, player.getWorld().getName()).size();
        for (int index = 1; index <= count; index++) {
            String value = Integer.toString(index);
            if (value.startsWith(prefix)) {
                suggestions.add(value);
            }
        }
        return suggestions;
    }

    private List<String> getCommandSuggestions(CommandContext context, int argumentIndex,
                                               String prefix, CommandLocals locals) throws CommandException {
        com.sk89q.worldedit.util.command.Dispatcher dispatcher = com.sk89q.worldedit.WorldEdit.getInstance()
                .getPlatformManager().getCommandManager().getDispatcher();
        for (int i = 0; i < argumentIndex && i < context.argsLength(); i++) {
            String alias = context.getString(i);
            if (i == 0 && alias.startsWith("/")) {
                alias = alias.substring(1);
            }
            com.sk89q.worldedit.util.command.CommandMapping mapping = dispatcher.get(alias);
            if (mapping == null || !(mapping.getCallable() instanceof com.sk89q.worldedit.util.command.Dispatcher)) {
                return Collections.emptyList();
            }
            dispatcher = (com.sk89q.worldedit.util.command.Dispatcher) mapping.getCallable();
        }
        return dispatcher.getSuggestions(prefix, locals);
    }

    private static boolean isBlockArgument(String argumentName) {
        return argumentName.contains("block") || argumentName.equals("pattern")
                || argumentName.equals("material") || argumentName.endsWith("-id");
    }

    private static void addSuggestions(List<String> destination, List<String> source) {
        for (String suggestion : source) {
            if (!destination.contains(suggestion)) {
                destination.add(suggestion);
            }
        }
    }

    /**
     * Get a list of value flags used by this command.
     *
     * @return a list of value flags
     */
    public Set<Character> getValueFlags() {
        return valueFlags;
    }

    @Override
    public SimpleDescription getDescription() {
        return description;
    }

    @Override
    public boolean testPermission(CommandLocals locals) {
        if (commandPermissions != null) {
            for (String perm : commandPermissions.value()) {
                if (builder.getAuthorizer().testPermission(locals, perm)) {
                    return true;
                }
            }

            return false;
        } else {
            return true;
        }
    }

    /**
     * Get the right {@link ArgumentStack}.
     * 
     * @param parameter the parameter
     * @param existing the existing scoped context
     * @return the context to use
     */
    private static ArgumentStack getScopedContext(Parameter parameter, ArgumentStack existing) {
        if (parameter.getFlag() != null) {
            CommandContext context = existing.getContext();
            
            if (parameter.isValueFlag()) {
                return new StringArgumentStack(context, context.getFlag(parameter.getFlag()), false);
            } else {
                String v = context.hasFlag(parameter.getFlag()) ? "true" : "false";
                return new StringArgumentStack(context, v, true);
            }
        }
        
        return existing;
    }
    
    /**
     * Get whether a parameter is allowed to consume arguments.
     * 
     * @param i the index of the parameter
     * @param scoped the scoped context
     * @return true if arguments may be consumed
     */
    private boolean mayConsumeArguments(int i, ContextArgumentStack scoped) {
        CommandContext context = scoped.getContext();
        ParameterData parameter = parameters[i];
        
        // Flag parameters: Always consume
        // Required non-flag parameters: Always consume
        // Optional non-flag parameters:
        //     - Before required parameters: Consume if there are 'left over' args
        //     - At the end: Always consumes

        if (parameter.isOptional()) {
            if (parameter.getFlag() != null) {
                return !parameter.isValueFlag() || context.hasFlag(parameter.getFlag());
            } else {
                int numberFree = context.argsLength() - scoped.position();
                for (int j = i; j < parameters.length; j++) {
                    if (parameters[j].isNonFlagConsumer() && !parameters[j].isOptional()) {
                        // We already checked if the consumed count was > -1
                        // when we created this object
                        numberFree -= parameters[j].getConsumedCount();
                    }
                }

                // Skip this optional parameter
                if (numberFree < 1) {
                    return false;
                }
            }
        }
        
        return true;
    }
    
    /**
     * Get the default value for a parameter.
     * 
     * @param i the index of the parameter
     * @param scoped the scoped context
     * @return a value
     * @throws ParameterException on an error
     * @throws CommandException on an error
     */
    private Object getDefaultValue(int i, ContextArgumentStack scoped) throws ParameterException, CommandException, InvocationTargetException {
        CommandContext context = scoped.getContext();
        ParameterData parameter = parameters[i];
        
        String[] defaultValue = parameter.getDefaultValue();
        if (defaultValue != null) {
            try {
                return parameter.getBinding().bind(parameter, new StringArgumentStack(context, defaultValue, false), false);
            } catch (MissingParameterException e) {
                throw new ParametricException(
                        "The default value of the parameter using the binding " + 
                        parameter.getBinding().getClass() + " in the method\n" +
                        method.toGenericString() + "\nis invalid");
            }
        }
        
        return null;
    }

    
    /**
     * Check to see if all arguments, including flag arguments, were consumed.
     * 
     * @param scoped the argument scope 
     * @throws UnconsumedParameterException thrown if parameters were not consumed
     */
    private void checkUnconsumed(ContextArgumentStack scoped) throws UnconsumedParameterException {
        CommandContext context = scoped.getContext();
        String unconsumed;
        String unconsumedFlags = getUnusedFlags(context);
        
        if ((unconsumed = scoped.getUnconsumed()) != null) {
            throw new UnconsumedParameterException(unconsumed + " " + unconsumedFlags);
        }
        
        if (unconsumedFlags != null) {
            throw new UnconsumedParameterException(unconsumedFlags);
        }
    }
    
    /**
     * Get any unused flag arguments.
     * 
     * @param context the command context
     */
    private String getUnusedFlags(CommandContext context) {
        if (!anyFlags) {
            Set<Character> unusedFlags = null;
            for (char flag : context.getFlags()) {
                boolean found = false;

                if (legacyFlags.contains(flag)) {
                    break;
                }

                for (ParameterData parameter : parameters) {
                    Character paramFlag = parameter.getFlag();
                    if (paramFlag != null && flag == paramFlag) {
                        found = true;
                        break;
                    }
                }

                if (!found) {
                    if (unusedFlags == null) {
                        unusedFlags = new HashSet<Character>();
                    }
                    unusedFlags.add(flag);
                }
            }

            if (unusedFlags != null) {
                StringBuilder builder = new StringBuilder();
                for (Character flag : unusedFlags) {
                    builder.append("-").append(flag).append(" ");
                }

                return builder.toString().trim();
            }
        }

        return null;
    }
    
    /**
     * Generate a name for a parameter.
     * 
     * @param type the type
     * @param classifier the classifier
     * @param index the index
     * @return a generated name
     */
    private static String generateName(Type type, Annotation classifier, int index) {
        if (classifier != null) {
            return classifier.annotationType().getSimpleName().toLowerCase();
        } else {
            if (type instanceof Class<?>) {
                return ((Class<?>) type).getSimpleName().toLowerCase();
            } else {
                return "unknown" + index;
            }
        }
    }

}
