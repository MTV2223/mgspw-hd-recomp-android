package com.mgshd.recomp;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.UriPermission;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import android.text.InputFilter;
import android.text.SpannableStringBuilder;
import android.text.style.BulletSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.Toast;

import java.io.FileInputStream;
import java.util.ArrayList;
import java.util.List;

/** Start screen: play, disc image, GPU driver, resolution and logs. Works with a gamepad. */
public class LauncherActivity extends Activity {
  private static final int PICK_DISC = 1, PICK_DRIVER = 2, SAVE_COPY = 3;

  private LauncherView view;
  /** Whether the question about the full disc image is on the screen. */
  private boolean asking;
  private LauncherView.Row disc, trim, touch, driver, fast, fps, record, rate, picture, online, server, player, logos, icon, lobby;
  /** The game's own picture if there is one, and when its file was made. */
  private Bitmap art;
  private long artDate;
  /** What the messages on the screen were made from. */
  private String live = "";

  @Override
  protected void onCreate(Bundle state) {
    super.onCreate(state);
    Drivers.addIncluded(this);
    getWindow().setDecorFitsSystemWindows(false);
    view = new LauncherView(this, Game.of(this).title, Game.of(this).background(this));
    view.play.setOnClickListener(play -> play());
    view.addFold("What's new", "Version " + Logs.version(this), news(Game.of(this)));
    disc = view.addRow("Game disc", () -> pick(PICK_DISC, "*/*"));
    trim = view.addRow("Free up space", this::offerTrim);
    touch = view.addRow("Touch controls", () -> {
      TouchChoice.next(this);
      refresh();
    });
    if (Game.of(this).online) {
      online = view.addRow("Online play", this::chooseOnline);
      server = view.addRow("Send room code", this::sendCode);
      lobby = view.addRow("Public lobby", this::checkServer);
      player = view.addRow("Online name", () -> chooseName("Save", null, false));
    }
    if (Game.of(this).halfRate) {
      rate = view.addRow("Frame rate", () -> toggle(Options.HALF_RATE, Options.halfRate(this)));
    }
    if (!Game.of(this).pictures.isEmpty()) {
      picture = view.addRow("Resolution", this::choosePicture);
    }
    logos = view.addRow("Skip intro logos", () -> toggle(Options.SKIP_LOGOS, Options.skipLogos(this)));
    if (Game.of(this).art != null) {
      icon = view.addRow("Home screen icon", this::addIcon);
    }
    driver = view.addRow("Graphics driver", this::chooseDriver);
    fps = view.addRow("Frame rate counter", () -> toggle(Options.FPS, Options.fps(this)));
    fast = view.addRow("Fast graphics", () -> toggle(Options.FAST, Options.fastGraphics(this)));
    record = view.addRow("Test log", () -> {
      Options.of(this).edit()
          .putInt(Options.RECORD, (Options.record(this) + 1) % Options.RECORD_NAMES.length)
          .commit();
      refresh();
    });
    view.addHeading("Other Metal Gear games");
    for (String[] project : Game.PROJECTS) {
      if (!project[0].equals(Game.of(this).id)) {
        view.addRow(project[1], () -> open(project[2])).set("Get it on GitHub");
      }
    }
    view.addFooter(new String[] {"Share logs", "About and licenses"},
        new Runnable[] {this::exportLogs, this::about});
    view.version.setText("Version " + Logs.version(this));
    setContentView(view);
    view.play.requestFocus();
    refresh();
  }

  /** Looks for the game's own picture: on the disc, or what the title screen left. */
  private void findArt() {
    Game game = Game.of(this);
    if (game.art == null) {
      return;
    }
    new Thread(() -> {
      Art.fromDisc(this);
      long date = Art.file(this).lastModified();
      if (date == artDate) {
        return;
      }
      Bitmap found = Art.load(this);
      runOnUiThread(() -> {
        if (!isFinishing() && !isDestroyed()) {
          art = found;
          artDate = date;
          view.setPicture(found, Art.of(this));
          IconWidget.update(this);
          refresh();
          offerIcon();
        }
      });
    }, "Art").start();
  }

  /** Once, when there is a picture. Android does not let an app change its own icon to one. */
  private void offerIcon() {
    if (art == null || Options.of(this).getBoolean(Options.ICON_OFFERED, false) || BuildService.STATE.building
        || !Art.canAddIcon(this)) {
      return;
    }
    Options.of(this).edit().putBoolean(Options.ICON_OFFERED, true).commit();
    new AlertDialog.Builder(this).setTitle("Icon with the game's art")
        .setMessage("Put an icon with this picture on your home screen? You can do it later too, at Home screen"
            + " icon.\n\nIf you do not want the old icon there any more, hold it and choose Remove. Do not choose"
            + " Uninstall, which deletes the game and its saves.")
        .setPositiveButton("Add the icon", (dialog, which) -> addIcon())
        .setNegativeButton("Not now", null).show();
  }

  private void addIcon() {
    Game game = Game.of(this);
    if (art == null) {
      toast(game.art.disc.isEmpty()
          ? "The app takes the picture from the title screen. Play until you see it once."
          : "Choose your disc first. The picture is on it.");
    } else if (!Art.addIcon(this, art)) {
      toast("This device's home screen does not take icons from apps.");
    }
  }

  /** What each version changed, as one text. */
  static CharSequence news(Game game) {
    SpannableStringBuilder text = new SpannableStringBuilder();
    for (Game.Release release : game.releases) {
      if (text.length() > 0) {
        text.append("\n\n");
      }
      int start = text.length();
      text.append("Version ").append(release.version);
      text.setSpan(new ForegroundColorSpan(Look.FOAM), start, text.length(), 0);
      text.setSpan(new StyleSpan(Typeface.BOLD), start, text.length(), 0);
      for (String change : release.changes) {
        text.append("\n");
        start = text.length();
        text.append(change);
        text.setSpan(new BulletSpan(16, Look.SIGNAL), start, text.length(), 0);
      }
    }
    return text;
  }

  private void open(String page) {
    try {
      startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(page)));
    } catch (ActivityNotFoundException e) {
      toast("There is no browser to open " + page);
    }
  }

  /** Plays, or first builds the game from the disc. */
  private void play() {
    if (BuildService.STATE.building && BuildService.STATE.trim) {
      new AlertDialog.Builder(this).setTitle("Stop copying?")
          .setMessage("The unfinished copy is deleted. The full image stays as it is.")
          .setPositiveButton("Keep copying", null)
          .setNegativeButton("Stop", (d, which) -> BuildService.cancel()).show();
    } else if (BuildService.STATE.building) {
      new AlertDialog.Builder(this).setTitle("Stop building?")
          .setMessage("The finished parts are kept, and the next build continues from there.")
          .setPositiveButton("Keep building", null)
          .setNegativeButton("Stop", (d, which) -> BuildService.cancel()).show();
    } else if (BuildService.isReady(this)) {
      if (Game.of(this).online && Options.player(this).isEmpty() && !Options.of(this).contains(Options.ONLINE)) {
        chooseName("Play", () -> startActivity(new Intent(this, GameActivity.class)), true);
      } else {
        startActivity(new Intent(this, GameActivity.class));
      }
    } else if (!BuildService.isUpdate(this)
        && Options.of(this).getString(Options.DISC, "").isEmpty()) {
      pick(PICK_DISC, "*/*");
    } else {
      startForegroundService(new Intent(this, BuildService.class));
    }
  }

  @Override
  protected void onStart() {
    super.onStart();
    BuildService.onChange = this::refresh;
    String partial = Options.of(this).getString(Options.PARTIAL, "");
    if (!partial.isEmpty() && !BuildService.STATE.building) {  // the app was closed while it copied
      BuildService.delete(this, Uri.parse(partial));
      Options.of(this).edit().remove(Options.PARTIAL).commit();
    }
    if (BuildService.isUpdate(this) && !BuildService.STATE.building
        && BuildService.STATE.error == null) {
      startForegroundService(new Intent(this, BuildService.class));
    }
    refresh();
    findArt();
    checkServer();
    showLive();
    new Thread(() -> {
      if (Live.load(this)) {
        runOnUiThread(() -> {
          if (!isFinishing() && !isDestroyed()) {
            showLive();
          }
        });
      }
    }, "Live").start();
  }

  /** A newer version and the messages of today. */
  private void showLive() {
    String newest = Options.of(this).getString(Options.NEWEST, ""), own = Logs.version(this);
    String today = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT).format(new java.util.Date());
    String file = Options.of(this).getString(Options.MESSAGES, "");
    String shown = newest + "\n" + own + "\n" + today + "\n" + file;
    if (shown.equals(live)) {
      return;  // so that the controller's focus stays where it is
    }
    live = shown;
    view.clearLive();
    if (Live.isNewer(newest, own)) {
      view.addLive("Version " + newest + " is out", "You have " + own + ". Press here to get it. Install it over"
          + " this one, your saves stay.", () -> open(Game.of(this).page() + "/releases/latest"));
    }
    for (Live.Message message : Live.messages(file, today, Game.of(this).id)) {
      view.addLive(message.title, message.text, () -> {
        AlertDialog.Builder dialog = new AlertDialog.Builder(this)
            .setTitle(message.title.isEmpty() ? "Message" : message.title)
            .setMessage(message.link.isEmpty() ? message.text : message.text + "\n\n" + message.link)
            .setNegativeButton("Close", null);
        if (!message.link.isEmpty()) {
          dialog.setPositiveButton("Open the link", (d, which) -> open(message.link));
        }
        dialog.show();
      });
    }
  }

  @Override
  protected void onStop() {
    BuildService.onChange = null;
    super.onStop();
  }

  @Override
  public void onWindowFocusChanged(boolean focused) {
    super.onWindowFocusChanged(focused);
    WindowInsetsController bars = getWindow().getInsetsController();
    if (focused && bars != null) {
      bars.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
      bars.hide(WindowInsets.Type.systemBars());
    }
  }

  /** Offers a copy of the disc image that has only this game. */
  private void offerTrim() {
    String uri = Options.of(this).getString(Options.DISC, "");
    if (uri.isEmpty()) {
      pick(PICK_DISC, "*/*");
      return;
    }
    if (BuildService.STATE.building) {
      toast("Wait until this is finished.");
      return;
    }
    Game game = Game.of(this);
    new Thread(() -> {
      String problem = null;
      long full = 0, small = 0;
      try (ParcelFileDescriptor file = getContentResolver().openFileDescriptor(Uri.parse(uri), "r");
          FileInputStream image = new FileInputStream(file.getFileDescriptor())) {
        full = image.getChannel().size();
        small = new DiscTrimmer(image.getChannel(), game.trim).size();
      } catch (GameBuilder.BuildException e) {
        problem = e.getMessage();
      } catch (Exception e) {
        problem = "The disc image can't be read. Choose it again.";
      }
      String error = problem;
      long from = full, to = small;
      runOnUiThread(() -> {
        if (isFinishing() || isDestroyed()) {
          return;
        }
        AlertDialog.Builder dialog = new AlertDialog.Builder(this).setTitle("Free up space: trim the disc image");
        if (error != null) {
          dialog.setMessage(error).setPositiveButton("Close", null).show();
        } else if (from - to < 200 << 20) {
          dialog.setMessage("This image is already small. It has only what the game needs.")
              .setPositiveButton("Close", null).show();
        } else {
          dialog.setMessage(trimText(game, from, to))
              .setPositiveButton("Trim it", (d, which) -> {
                Intent save = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                save.addCategory(Intent.CATEGORY_OPENABLE);
                save.setType("application/octet-stream");
                save.putExtra(Intent.EXTRA_TITLE, game.title + " only.iso");
                startActivityForResult(save, SAVE_COPY);
              })
              .setNegativeButton("Cancel", null).show();
        }
      });
    }, "Plan").start();
  }

  /** What the player should know before trimming. */
  static String trimText(Game game, long full, long small) {
    String sizes = "The new image takes " + BuildService.gigabytes(small) + " instead of "
        + BuildService.gigabytes(full) + ". That much has to be free while it is made. You do not have"
        + " to build the game again.\n\n";
    if (game.discNeighbor.isEmpty()) {
      return "Trimming takes the empty space out of your disc image. The game still works as normal, with"
          + " everything in it.\n\n" + sizes + "Keep your ISO, even after trimming: the game reads its data"
          + " from it while you play. Keep the full original somewhere safe too, such as on a PC.";
    }
    return "Only do this if you want " + game.title + " and not " + game.discNeighbor + ". Both are on this"
        + " disc image, and the trimmed one has only " + game.title + ".\n\n" + sizes
        + "Keep the trimmed ISO: the game reads its data from it while you play. If you want both games, keep"
        + " the full image, or trim it in each app before you delete it.";
  }

  /** After a copy: tells why it failed, or asks about the full image. */
  private void finishTrim() {
    BuildService.State state = BuildService.STATE;
    if (state.building || asking) {
      return;
    }
    if (state.trimError != null) {
      String error = state.trimError;
      state.trimError = null;
      if (!error.isEmpty()) {  // empty: the player stopped it
        new AlertDialog.Builder(this).setTitle("Not trimmed").setMessage(error)
            .setPositiveButton("Close", null).show();
      }
      return;
    }
    String old = Options.of(this).getString(Options.OLD_DISC, "");
    if (old.isEmpty() || old.equals(Options.of(this).getString(Options.DISC, ""))) {
      return;
    }
    asking = true;
    Uri uri = Uri.parse(old);
    String name = nameOf(uri), other = Game.of(this).discNeighbor;
    if (!mayDelete(uri)) {  // chosen in an older version, or Android gave no right to
      new AlertDialog.Builder(this).setTitle("The trimmed image is ready").setCancelable(false)
          .setMessage("It is complete and checked, and the game uses it now.\n\nTo free the space, delete "
              + name + " in your file manager."
              + (other.isEmpty() ? "" : " " + other + " still needs it, unless you trimmed it in that app too."))
          .setPositiveButton("OK", (d, which) -> forget(uri)).show();
      return;
    }
    new AlertDialog.Builder(this).setTitle("Delete the full image?").setCancelable(false)
        .setMessage("The trimmed image is complete and checked, and the game uses it now.\n\n" + name
            + " is not needed for " + Game.of(this).title + " any more."
            + (other.isEmpty() ? "" : " " + other + " still needs it, unless you trimmed it in that app too."))
        .setPositiveButton("Keep it", (d, which) -> forget(uri))
        .setNegativeButton("Delete it", (d, which) -> {
          if (BuildService.delete(this, uri)) {
            toast("Deleted " + name);
          } else {
            new AlertDialog.Builder(this).setTitle("Not deleted")
                .setMessage("Android did not let the app delete it. You can delete " + name
                    + " in your file manager.").setPositiveButton("Close", null).show();
          }
          forget(uri);
        }).show();
  }

  private boolean mayDelete(Uri uri) {
    for (UriPermission permission : getContentResolver().getPersistedUriPermissions()) {
      if (permission.getUri().equals(uri) && permission.isWritePermission()) {
        return true;
      }
    }
    return false;
  }

  private void forget(Uri old) {
    asking = false;
    Options.of(this).edit().remove(Options.OLD_DISC).commit();
    try {
      getContentResolver().releasePersistableUriPermission(old,
          Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
    } catch (SecurityException ignored) {
      // Deleted.
    }
    refresh();
  }

  private void toggle(String key, boolean value) {
    Options.of(this).edit().putBoolean(key, !value).commit();
    refresh();
  }

  private void refresh() {
    String uri = Options.of(this).getString(Options.DISC, "");
    disc.set(uri.isEmpty() ? "Choose your disc " + Game.of(this).disc + " image" : nameOf(Uri.parse(uri)));
    long size = uri.isEmpty() ? 0 : sizeOf(Uri.parse(uri));
    trim.set("Trim disc image" + (size == 0 ? "" : ", " + BuildService.gigabytes(size)));
    touch.set(TouchChoice.name(this));
    Drivers.Driver chosen = Drivers.selected(this);
    driver.set(chosen == null ? "This device's own" : label(chosen));
    fast.set(Options.fastGraphics(this) ? "On" : "Off, for troubleshooting");
    fps.set(Options.fps(this) ? "On" : "Off");
    logos.set(Options.skipLogos(this) ? "On" : "Off");
    if (icon != null) {
      icon.set(art != null ? "Add with the game's art"
          : Game.of(this).art.disc.isEmpty() ? "After the first title screen" : "Choose your disc first");
    }
    if (rate != null) {
      rate.set(Options.halfRate(this) ? "30 FPS, saves power" : "60 FPS");
    }
    if (online != null) {
      String room = Options.room(this);
      boolean open = room.equals(Rooms.PUBLIC);
      online.set(!Options.online(this) ? "Off" : room.isEmpty() ? "Same Wi-Fi" : open ? "Public" : "Room " + room);
      server.view.setVisibility(Options.online(this) && !room.isEmpty() && !open ? View.VISIBLE : View.GONE);
      server.set(serverState);
      lobby.view.setVisibility(Options.online(this) && open ? View.VISIBLE : View.GONE);
      lobby.set(serverState);
      player.set(Options.player(this).isEmpty() ? "Choose a name" : Options.player(this));
    }
    if (picture != null) {
      picture.set(Options.picture(this).name);
    }
    record.set(Options.RECORD_NAMES[Options.record(this)]);
    refreshPlay(uri.isEmpty());
    finishTrim();
  }

  /** Off, the local network, or a room over the internet. Before the first time it asks for a name. */
  private void chooseOnline() {
    if (Options.player(this).isEmpty()) {
      chooseName("Next", this::chooseOnline, false);
      return;
    }
    String[] names = {"Off", "Same Wi-Fi", "Public, play with anyone", "Private, with a room code"};
    int now = !Options.online(this) ? 0 : Options.room(this).isEmpty() ? 1
        : Options.room(this).equals(Rooms.PUBLIC) ? 2 : 3;
    new AlertDialog.Builder(this).setTitle("Online play")
        .setSingleChoiceItems(names, now, (dialog, which) -> {
          dialog.dismiss();
          if (which == 3) {
            chooseRoom();
            return;
          }
          Options.of(this).edit().putBoolean(Options.ONLINE, which != 0).putBoolean(Options.IN_PUBLIC, which == 2)
              .putBoolean(Options.IN_ROOM, false).commit();
          refresh();
          if (which == 1 && now != 1) {
            explain("Everyone has to be on the same Wi-Fi and choose Same Wi-Fi here.");
          } else if (which == 2) {
            checkServer();
            if (now != 2) {
              explain("Everyone who chooses Public can find your matches and see your online name, so do not use"
                  + " your real one. To play only with friends, use a private room.");
            }
          }
        })
        .setNegativeButton("Cancel", null).show();
  }

  private void explain(String where) {
    new AlertDialog.Builder(this).setTitle("How to play together")
        .setMessage(where + "\n\nIn the game, go to Mother Base and choose Versus Ops. One of you hosts a"
            + " game, the others find it with Host Search. Everyone needs the same version of the app.")
        .setPositiveButton("OK", null).show();
  }

  /** Makes a room or takes the code of one. */
  private void chooseRoom() {
    String last = Options.of(this).getString(Options.ROOM, "");
    EditText code = new EditText(this);
    code.setSingleLine();
    code.setHint("Code from a friend, such as " + Rooms.newCode());
    code.setText(last);
    code.setSelection(code.length());
    code.setInputType(android.text.InputType.TYPE_CLASS_TEXT
        | android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
        | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
    new AlertDialog.Builder(this).setTitle("Room code")
        .setMessage("Friends with the same code can find each other over the internet. Make a new room and"
            + " send them the code, or type theirs. Up to 8 players fit in a room.")
        .setView(code)
        .setPositiveButton("Use this code", (dialog, which) -> {
          String text = Rooms.code(code.getText().toString());
          if (text == null) {
            toast("A room code has " + Rooms.LENGTH + " letters and digits.");
          } else {
            enter(text, false);
          }
        })
        .setNeutralButton("Make a new room", (dialog, which) -> enter(Rooms.newCode(), true))
        .setNegativeButton("Cancel", null).show();
  }

  private void enter(String code, boolean made) {
    Options.of(this).edit().putString(Options.ROOM, code).putBoolean(Options.IN_ROOM, true)
        .putBoolean(Options.IN_PUBLIC, false)
        .putBoolean(Options.ONLINE, true).commit();
    refresh();
    checkServer();
    if (made) {
      new AlertDialog.Builder(this).setTitle("Your room: " + code)
          .setMessage("Send the code to your friends. They choose it at Online play. Only people with the"
              + " code can join.\n\nThen in the game: Mother Base, Versus Ops. One of you hosts, the others"
              + " use Host Search.")
          .setPositiveButton("Send the code", (dialog, which) -> sendCode())
          .setNegativeButton("OK", null).show();
    } else {
      explain("You are in room " + code + ". Everyone needs the same code.");
    }
  }

  private void sendCode() {
    Intent send = new Intent(Intent.ACTION_SEND);
    send.setType("text/plain");
    send.putExtra(Intent.EXTRA_TEXT, "Play " + Game.of(this).title + " with me! Room code: "
        + Options.room(this) + " (at Online play in the HD Recomp app)");
    startActivity(Intent.createChooser(send, "Send the room code"));
  }

  private String serverState = "";

  private void checkServer() {
    if (!Game.of(this).online || !Options.online(this) || Options.room(this).isEmpty()) {
      return;
    }
    serverState = "looking for the server";
    refresh();
    new Thread(() -> {
      String state = Rooms.check(this);
      runOnUiThread(() -> {
        if (!isFinishing() && !isDestroyed()) {
          serverState = state;
          refresh();
        }
      });
    }, "Server").start();
  }

  /** Asks for the name that other players see. The first time it can also be left out. */
  private void chooseName(String button, Runnable next, boolean first) {
    EditText name = new EditText(this);
    name.setSingleLine();
    name.setHint("Your name, up to 15 letters");
    name.setText(Options.player(this));
    name.setSelection(name.length());
    // The game shows up to 15 letters of its own font.
    name.setFilters(new InputFilter[] {new InputFilter.LengthFilter(15),
        (text, start, end, target, from, to) ->
            text.subSequence(start, end).toString().replaceAll("[^A-Za-z0-9 _-]", "")});
    new AlertDialog.Builder(this).setTitle("Online name")
        .setMessage(first ? "Versus Ops lets you play with others over the internet. Choose the name that they see."
            + " Do not use your real one. You can change all of this later at Online play."
            : "Other players see this name in Versus Ops. You can change it here at any time.")
        .setView(name)
        .setPositiveButton(button, (dialog, which) -> {
          String text = name.getText().toString().trim();
          if (text.isEmpty()) {
            toast("Type a name first.");
            return;
          }
          put(Options.PLAYER, text);
          if (first) {
            Options.of(this).edit().putBoolean(Options.ONLINE, true).putBoolean(Options.IN_PUBLIC, true).commit();
          }
          refresh();
          if (next != null) {
            next.run();
          }
        })
        .setNegativeButton(first ? "Play offline" : "Cancel", (dialog, which) -> {
          if (first) {
            Options.of(this).edit().putBoolean(Options.ONLINE, false).putBoolean(Options.IN_PUBLIC, false).commit();
            next.run();
          }
        }).show();
  }

  private void choosePicture() {
    List<Game.Picture> pictures = Game.of(this).pictures;
    CharSequence[] names = new CharSequence[pictures.size()];
    for (int i = 0; i < names.length; ++i) {
      names[i] = pictures.get(i).name;
    }
    new AlertDialog.Builder(this).setTitle("Resolution")
        .setSingleChoiceItems(names, Options.pictureIndex(this), (dialog, which) -> {
          Options.of(this).edit().putString(Options.PICTURE, pictures.get(which).name).commit();
          dialog.dismiss();
          refresh();
        })
        .setNegativeButton("Cancel", null).show();
  }

  private void refreshPlay(boolean noDisc) {
    BuildService.State state = BuildService.STATE;
    if (state.building) {
      getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    } else {
      getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }
    boolean updating = state.building ? state.update
        : state.error == null && BuildService.isUpdate(this);
    if (state.building && state.trim) {
      view.setPlay("Copying " + (int) (state.done * 100) + "%", state.step + timeLeft(state), state.done);
    } else if (updating) {
      view.setPlay("Updating", "Finishing the update. This takes some seconds.", state.done);
    } else if (state.building) {
      view.setPlay("Building " + (int) (state.done * 100) + "%", state.step + timeLeft(state), state.done);
    } else if (BuildService.isReady(this)) {
      view.setPlay("Play", null, 1);
    } else if (state.error != null) {
      view.setPlay("Try again", state.error, 1);
    } else if (noDisc) {
      view.setPlay("Choose your disc",
          "The game is made on this device from your own disc " + Game.of(this).disc
              + " image. This happens once.", 1);
    } else {
      view.setPlay("Build the game",
          "Happens once and takes some minutes. Plug in the charger if the battery is low.", 1);
    }
  }

  private static String timeLeft(BuildService.State state) {
    if (state.done <= 0.15f) {
      return "";
    }
    long passed = System.currentTimeMillis() - state.began;
    long minutes = (long) Math.ceil(passed * (1 - state.done) / state.done / 60000);
    return ", about " + minutes + (minutes == 1 ? " minute left" : " minutes left");
  }

  private static String label(Drivers.Driver driver) {
    return Drivers.isIncluded(driver) ? "Turnip by Mr_Purple_666" : driver.name;
  }

  private void about() {
    String text;
    try (java.io.InputStream in = getAssets().open("licenses.txt")) {
      java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
      byte[] buffer = new byte[1 << 14];
      for (int n; (n = in.read(buffer)) > 0; ) {
        out.write(buffer, 0, n);
      }
      text = out.toString("UTF-8");
    } catch (java.io.IOException e) {
      text = "licenses.txt is missing.";
    }
    new AlertDialog.Builder(this).setTitle("About and licenses").setMessage(text)
        .setPositiveButton("Close", null).show();
  }

  private String nameOf(Uri uri) {
    String[] columns = {OpenableColumns.DISPLAY_NAME};
    try (Cursor cursor = getContentResolver().query(uri, columns, null, null, null)) {
      if (cursor != null && cursor.moveToFirst()) {
        return cursor.getString(0);
      }
    } catch (Exception ignored) {
      // Moved or deleted.
    }
    return "Not found, choose it again";
  }

  private long sizeOf(Uri uri) {
    String[] columns = {OpenableColumns.SIZE};
    try (Cursor cursor = getContentResolver().query(uri, columns, null, null, null)) {
      return cursor != null && cursor.moveToFirst() ? cursor.getLong(0) : 0;
    } catch (Exception e) {
      return 0;
    }
  }

  private void pick(int request, String type) {
    Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
    intent.addCategory(Intent.CATEGORY_OPENABLE);
    intent.setType(type);
    startActivityForResult(intent, request);
  }

  @Override
  protected void onActivityResult(int request, int result, Intent data) {
    super.onActivityResult(request, result, data);
    if (result != RESULT_OK || data == null || data.getData() == null) {
      return;
    }
    Uri uri = data.getData();
    if (request == PICK_DISC) {
      try {
        keepAccess(uri, data);
        put(Options.DISC, uri.toString());
        BuildService.STATE.error = null;
        findArt();
      } catch (SecurityException e) {
        toast("Android did not give lasting access to that file.");
      }
    } else if (request == SAVE_COPY) {
      try {
        keepAccess(uri, data);
        startForegroundService(new Intent(this, BuildService.class)
            .putExtra(BuildService.TRIM_TO, uri.toString()));
      } catch (SecurityException e) {
        toast("Android did not give lasting access to that file.");
      }
    } else if (request == PICK_DRIVER) {
      try {
        Drivers.Driver installed = Drivers.install(this, uri);
        put(Options.DRIVER, installed.folder.getName());
        toast("Installed " + installed.name);
      } catch (Exception e) {
        toast("Driver not installed. " + e.getMessage());
      }
    }
    refresh();
  }

  /** Lasting access. With writing, if Android allows it, the full image can be deleted later. */
  private void keepAccess(Uri uri, Intent data) {
    int flags = data.getFlags()
        & (Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
    try {
      getContentResolver().takePersistableUriPermission(uri, flags | Intent.FLAG_GRANT_READ_URI_PERMISSION);
    } catch (SecurityException e) {
      getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
    }
  }

  private void chooseDriver() {
    List<Drivers.Driver> drivers = Drivers.list(this);
    List<String> names = new ArrayList<>();
    names.add("This device's own");
    for (Drivers.Driver item : drivers) {
      names.add(label(item));
    }
    names.add("Import a Turnip ZIP...");
    AlertDialog.Builder dialog = new AlertDialog.Builder(this).setTitle("Graphics driver").setItems(
        names.toArray(new String[0]), (d, which) -> {
          if (which == names.size() - 1) {
            pick(PICK_DRIVER, "*/*");
            return;
          }
          put(Options.DRIVER, which == 0 ? "" : drivers.get(which - 1).folder.getName());
          refresh();
        });
    Drivers.Driver chosen = Drivers.selected(this);
    if (chosen != null && !Drivers.isIncluded(chosen)) {
      dialog.setNeutralButton("Delete " + chosen.name, (d, which) -> {
        Drivers.delete(chosen.folder);
        put(Options.DRIVER, "");
        refresh();
      });
    }
    dialog.show();
  }

  /** Saves the ZIP in Download and offers to share it. */
  private void exportLogs() {
    try {
      Uri zip = Logs.save(this);
      toast("Saved Download/" + nameOf(zip));
      Intent send = new Intent(Intent.ACTION_SEND);
      send.setType("application/zip");
      send.putExtra(Intent.EXTRA_STREAM, zip);
      send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
      startActivity(Intent.createChooser(send, "Send the logs (also saved in Download)"));
    } catch (Exception e) {
      toast("Logs not exported. " + e.getMessage());
    }
  }

  private void put(String key, String value) {
    SharedPreferences.Editor editor = Options.of(this).edit();
    editor.putString(key, value).commit();  // on disk before the game process reads it
  }

  private void toast(String text) {
    Toast.makeText(this, text, Toast.LENGTH_LONG).show();
  }
}
