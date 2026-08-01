/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  net.minecraft.client.Minecraft
 *  net.minecraft.client.entity.EntityPlayerSP
 *  net.minecraft.command.CommandBase
 *  net.minecraft.command.CommandException
 *  net.minecraft.command.ICommand
 *  net.minecraft.command.ICommandSender
 *  net.minecraft.entity.player.EntityPlayer
 *  net.minecraft.util.BlockPos
 *  net.minecraftforge.client.ClientCommandHandler
 */
package com.dino;

import com.dino.DinoPathMod;
import com.dino.NavigationProfile;
import com.dino.NavigationService;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.command.CommandBase;
import net.minecraft.command.CommandException;
import net.minecraft.command.ICommand;
import net.minecraft.command.ICommandSender;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.BlockPos;
import net.minecraftforge.client.ClientCommandHandler;

final class ClientCommands {
    private ClientCommands() {
    }

    static void register(NavigationService navigation) {
        ClientCommandHandler.instance.registerCommand((ICommand)new GoToCommand(navigation));
        ClientCommandHandler.instance.registerCommand((ICommand)new FollowCommand(navigation));
        ClientCommandHandler.instance.registerCommand((ICommand)new CancelCommand(navigation));
        ClientCommandHandler.instance.registerCommand((ICommand)new PathModeCommand(navigation));
    }

    private static int floor(double value) {
        int integer = (int)value;
        return value < (double)integer ? integer - 1 : integer;
    }

    private static final class PathModeCommand
    extends ClientCommand {
        PathModeCommand(NavigationService navigation) {
            super(navigation);
        }

        public String getCommandName() {
            return "pathmode";
        }

        public String getCommandUsage(ICommandSender sender) {
            return "/pathmode [basic|traverse|build]";
        }

        public void processCommand(ICommandSender sender, String[] arguments) throws CommandException {
            if (arguments.length == 0) {
                DinoPathMod.message(this.navigation.profileDescription());
                return;
            }
            if (arguments.length != 1) {
                DinoPathMod.message("Usage: " + this.getCommandUsage(sender));
                return;
            }
            NavigationProfile profile = NavigationProfile.parse(arguments[0]);
            if (profile == null) {
                DinoPathMod.message("Mode must be basic, traverse, or build.");
                return;
            }
            this.navigation.setProfile(profile);
        }

        public List<String> addTabCompletionOptions(ICommandSender sender, String[] arguments, BlockPos position) {
            if (arguments.length != 1) {
                return Collections.emptyList();
            }
            return PathModeCommand.getListOfStringsMatchingLastWord((String[])arguments, (String[])new String[]{"basic", "traverse", "build"});
        }
    }

    private static final class CancelCommand
    extends ClientCommand {
        CancelCommand(NavigationService navigation) {
            super(navigation);
        }

        public String getCommandName() {
            return "cancel";
        }

        public String getCommandUsage(ICommandSender sender) {
            return "/cancel";
        }

        public void processCommand(ICommandSender sender, String[] arguments) throws CommandException {
            if (arguments.length != 0) {
                DinoPathMod.message("Usage: " + this.getCommandUsage(sender));
                return;
            }
            this.navigation.cancelByUser();
        }
    }

    private static final class FollowCommand
    extends ClientCommand {
        FollowCommand(NavigationService navigation) {
            super(navigation);
        }

        public String getCommandName() {
            return "follow";
        }

        public String getCommandUsage(ICommandSender sender) {
            return "/follow <player>";
        }

        public void processCommand(ICommandSender sender, String[] arguments) throws CommandException {
            if (arguments.length != 1) {
                DinoPathMod.message("Usage: " + this.getCommandUsage(sender));
                return;
            }
            if (!this.navigation.follow(arguments[0])) {
                DinoPathMod.message("Could not find that player in the loaded world.");
            }
        }

        public List<String> addTabCompletionOptions(ICommandSender sender, String[] arguments, BlockPos position) {
            if (arguments.length != 1 || Minecraft.getMinecraft().theWorld == null) {
                return Collections.emptyList();
            }
            ArrayList<String> names = new ArrayList<String>();
            for (Object value : Minecraft.getMinecraft().theWorld.playerEntities) {
                EntityPlayer player = (EntityPlayer)value;
                if (player == Minecraft.getMinecraft().thePlayer) continue;
                names.add(player.getName());
            }
            return FollowCommand.getListOfStringsMatchingLastWord((String[])arguments, (String[])names.toArray(new String[names.size()]));
        }
    }

    private static final class GoToCommand
    extends ClientCommand {
        GoToCommand(NavigationService navigation) {
            super(navigation);
        }

        public String getCommandName() {
            return "goto";
        }

        public String getCommandUsage(ICommandSender sender) {
            return "/goto <x> <y> <z>";
        }

        public void processCommand(ICommandSender sender, String[] arguments) throws CommandException {
            if (arguments.length != 3 || Minecraft.getMinecraft().thePlayer == null) {
                DinoPathMod.message("Usage: " + this.getCommandUsage(sender));
                return;
            }
            try {
                EntityPlayerSP player = Minecraft.getMinecraft().thePlayer;
                int x = GoToCommand.coordinate(arguments[0], player.posX);
                int y = GoToCommand.coordinate(arguments[1], player.posY);
                int z = GoToCommand.coordinate(arguments[2], player.posZ);
                this.navigation.goTo(x, y, z);
            }
            catch (NumberFormatException error) {
                DinoPathMod.message("Coordinates must be integers or ~relative integers.");
            }
        }

        private static int coordinate(String value, double base) {
            if (value.startsWith("~")) {
                String delta = value.substring(1);
                return ClientCommands.floor(base) + (delta.isEmpty() ? 0 : Integer.parseInt(delta));
            }
            return Integer.parseInt(value);
        }
    }

    private static abstract class ClientCommand
    extends CommandBase {
        final NavigationService navigation;

        ClientCommand(NavigationService navigation) {
            this.navigation = navigation;
        }

        public int getRequiredPermissionLevel() {
            return 0;
        }

        public boolean canCommandSenderUseCommand(ICommandSender sender) {
            return true;
        }
    }
}

