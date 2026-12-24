<p align="center"><img src="docs/media/logo.png" width="360" alt="Dark Souls II: Scholar of the First Sin"></p>

<h1 align="center">Dark Souls II: Scholar of the First Sin, native on Android</h1>

<p align="center">An unofficial native Android (arm64) port of the <b>Xbox 360</b> release, made by static recompilation.<br>
Bring your own copy of the game. No game files are included.<br>
On dual-screen handhelds such as the AYN Thor, the HUD can live on the second screen (<a href="#second-screen-ayn-thor-and-other-dual-screen-handhelds">see below</a>).<br>
How it runs on your phone's GPU: <a href="#phones-and-gpus-what-to-expect">phones and GPUs</a>.</p>

<p align="center"><b>Beta:</b> playable, and looking for testers on more phones and handhelds (<a href="#help-test">help test</a>).</p>

<p align="center">
<img src="docs/media/motion/majula.gif" width="640" alt="Walking through Majula">
</p>

<p align="center">
<img src="docs/media/screens/first_scene.jpg" width="49%" alt="The first scene: Things Betwixt by moonlight">
<img src="docs/media/screens/03.jpg" width="49%" alt="Majula">
<img src="docs/media/screens/cutscene_hut.jpg" width="49%" alt="Opening cutscene: the witches' hut">
<img src="docs/media/screens/cutscene_crone.jpg" width="49%" alt="Opening cutscene: one of the three crones">
</p>

<p align="center"><sub>Walking through Majula; the very first scene (Things Betwixt by moonlight) and Majula; the opening
cutscene in the witches' hut, rendered in real time. All captured on an AYN Thor at the 60 fps setting.</sub></p>

<p align="center">
<img src="docs/media/screens/dual_combat.jpg" width="40%" alt="The AYN Thor's two screens: the game on top, the HUD on the bottom screen">
</p>

<p align="center"><sub>Both screens of an AYN Thor: the game on top, its HUD (HP, stamina, equipment, effects, souls,
damage figures) on the second screen.</sub></p>

## Phones and GPUs: what to expect

From our own devices and from players' reports and logs (linked). Frame rates depend on the place in the game, the
settings and how warm the phone gets. Snapdragon (Adreno) runs best; Mali is slow so far; other GPUs are barely
tested. Reports from more phones help ([help test](#help-test)).

| GPU | Chip (phones reported) | How it runs | Notes |
|---|---|---|---|
| **Adreno 830 / 825** | Snapdragon 8 Elite (Galaxy S25), 8s Gen 4 (POCO F7) | **Good:** 60 fps at 720p; about 40 fps at 1080p with Fill screen (S25) | Rare one-frame flashes at 1080p (720p has none). A 40 fps cap keeps the phone cooler ([#22](https://github.com/Lazaer-YZY/ds2-sotfs-recomp/issues/22)) |
| **Adreno 740** | Snapdragon 8 Gen 2 (AYN Thor, the development device) | **Good:** 60 fps at 720p (1% low 48-56, about 7.7 W); about 46 fps at 1080p | Keep the bundled Stable Turnip v2 (R3 draws the scene nearly black on this GPU) |
| **Adreno 735** | Snapdragon 8s Gen 3 (POCO F6, HONOR tablet) | **Good:** 60 fps at 720p, 45-60 once hot; low 30s in the Cardinal Tower ([#26](https://github.com/Lazaer-YZY/ds2-sotfs-recomp/issues/26), [#31](https://github.com/Lazaer-YZY/ds2-sotfs-recomp/issues/31)) | "Smoother 60" helps on 120 / 144 Hz screens |
| **Adreno 720** | Snapdragon 7 Gen 3 (Motorola Edge 50 Pro) | **Playable:** 45-48 fps at 540p ([#34](https://github.com/Lazaer-YZY/ds2-sotfs-recomp/issues/34)) | R3 is the default here from 0.5.11 (Stable Turnip v2 draws rainbow-coloured ground here) |
| **Adreno 710** | Snapdragon 7s Gen 2 | **Slow:** about 23 fps at 720p, 25-30 at 540p / 30 fps ([#5](https://github.com/Lazaer-YZY/ds2-sotfs-recomp/issues/5)) | |
| **Adreno 650 / 660** | Snapdragon 865 / 870 (Retroid Pocket 5, POCO F3), 888 (Xiaomi 11T Pro) | **Playable:** 30 fps at 720p / 30 fps; about 50 fps at 720p uncapped (650) ([#8](https://github.com/Lazaer-YZY/ds2-sotfs-recomp/issues/8), [#24](https://github.com/Lazaer-YZY/ds2-sotfs-recomp/issues/24), [#30](https://github.com/Lazaer-YZY/ds2-sotfs-recomp/issues/30)) | R3 is the default here from 0.5.11 (Stable Turnip v2 crashes at 720p on these GPUs) |
| **Adreno 640** | Snapdragon 855 (Galaxy S10) | **Playable:** 30 fps at 720p / 30 fps; about 42 fps at 720p / 60 fps | R3 is the default here from 0.5.11 (Stable Turnip v2 loses the GPU at 720p / 30 fps) |
| **Mali-G615** | Dimensity 8300 / 8350 (POCO X6 Pro, Tecno) | **Playable at low resolution:** a steady 30 fps at 432p, 24-26 at 540p ([#16](https://github.com/Lazaer-YZY/ds2-sotfs-recomp/issues/16), [#21](https://github.com/Lazaer-YZY/ds2-sotfs-recomp/issues/21)) | Use the phone's own (Arm) driver; PanVK is slower |
| **Mali-G720** | Dimensity 8400 (POCO X7 Pro) | **Too slow so far:** 10-15 fps, even at 360p ([#27](https://github.com/Lazaer-YZY/ds2-sotfs-recomp/issues/27)) | Logs wanted |
| **Mali-G68 / G57 / G52** | Dimensity 920, Exynos 1280, MT6789, Helio G85 | **Too slow, or does not start** ([#4](https://github.com/Lazaer-YZY/ds2-sotfs-recomp/issues/4), [#12](https://github.com/Lazaer-YZY/ds2-sotfs-recomp/issues/12), [#15](https://github.com/Lazaer-YZY/ds2-sotfs-recomp/issues/15), [#32](https://github.com/Lazaer-YZY/ds2-sotfs-recomp/issues/32)) | |
| **PowerVR BXM-8-256** | Dimensity 7060 (Moto g56) | **Not working:** wrong colours, about 8 fps ([#25](https://github.com/Lazaer-YZY/ds2-sotfs-recomp/issues/25)) | |
| Others | Xclipse (Exynos), Mali-G610 / G710 / Immortalis, ... | No reports yet | Reports welcome |

**R3** is StevenMXZ's Turnip v27.0.0-R3, a newer build of the same open-source driver. From 0.5.11 the app carries it
and uses it by default on every Adreno 6xx (from 0.6.1) and the 720; other GPUs keep Stable Turnip v2. A driver you pick
yourself (Menu → Advanced → GPU driver) stays. **Mali:** we have no Mali device, so Mali support improves only
through players' tests and logs; a contributor with a Mali phone would be very welcome.

## What it is

**This is the Xbox 360 version of Scholar of the First Sin:** the original Dark Souls II with all the DLC and updates. The
changed enemy and item placement of the PS4, Xbox One and DirectX 11 PC versions is not in it
([#69](https://github.com/Lazaer-YZY/ds2-sotfs-recomp/issues/69)).

The game's PowerPC code (`Default.xex` v0.0.0.22, title `465307E4`) is translated ahead of time to C++ with the
[ReXGlue SDK](https://github.com/rexglue/rexglue-sdk), compiled for arm64 and linked with the SDK's runtime (Xbox 360
kernel, XAM, audio) and a Xenia-derived Vulkan renderer. It runs natively; it is not an emulator of the CPU.

Developed and measured on an **AYN Thor** (Snapdragon 8 Gen 2, Adreno 740) with the Mesa **Turnip** Vulkan driver,
which the app ships and loads by itself; also played on a Samsung Galaxy S25 (Snapdragon 8 Elite).

## Status

- Playable from the start of the game through Majula, with saves, cutscenes, audio and the Scholar DLC data.
- **Performance (AYN Thor, 60 fps setting, a walk through Majula):** 60 fps average, 1% low 48-56 fps, no frame over
  26 ms; GPU ~13.6 ms per frame at ~640 MHz; about 7.7 W for the whole device, CPU ~79 C and GPU ~68 C.
- Frame-rate options: 30, 40 and 60 fps, and "Smoother 60" on 120 Hz panels. Render resolution 360p / 432p / 540p /
  720p / 1080p / 1440p and AMD FSR 1 upscaling.
- **Fill screen** for screens that are not 16:9, at every resolution: on phones wider than 16:9 the game is drawn as
  wide as the screen, with more to see at the sides (the HUD and menus stay 16:9 in the middle); on 4:3 handhelds
  (and 3:2, 5:3) it fills the screen at its own shape (960x720 at 720p), the HUD and menus scaled to fit. Movies keep
  their shape.
- **Anti-aliasing** (FXAA) on the 3D scene only, so the HUD and text stay sharp.
- **Second screen HUD** on dual-screen handhelds such as the AYN Thor (see below).
- The game's own languages: English, French, German, Italian, Spanish, Brazilian Portuguese, Polish, Russian,
  Japanese, Korean and Traditional Chinese (Menu → Game → Language).
- Simple cheats in the Menu: infinite HP, infinite stamina, no equipment wear, and +10,000 souls.
- Touch controls with an editable layout and optional drag-to-look, or any game controller with its own button
  mapping; **Pause game** (Menu, and by itself when the game leaves the screen); save backups to a folder of your
  choice and a **sync folder** to carry one save between devices with Syncthing or a similar app; a GPU driver
  manager, GPU compatibility options, a performance overlay, and **Report a problem on GitHub** (logs and a prefilled issue form) straight from the phone.
- Known issues: short frame-time dips while new areas stream in; the heaviest views (the burning gate in the Forest
  of Fallen Giants) run at 55-58 fps on the Thor, whose GPU is then at its top clock. At 1080p, rare single frames
  of the wrong picture on the Adreno 830 (720p has none). Phones and GPUs:
  [what to expect](#phones-and-gpus-what-to-expect). See the issue list.

## Second screen (AYN Thor and other dual-screen handhelds)

On a device with a second display, Menu → Second screen → **Second screen HUD** moves the HUD to the bottom screen: HP and stamina,
the four equipment slots, effect icons (tap one to see the equipped items behind it), souls and damage figures, drawn
with the game's own art from your discs. Without a character it shows the game's logo; menus keep it, warps and
loading screens dim it.

<p align="center">
<img src="docs/media/motion/dual_buff_label.gif" width="400" alt="Tapping a buff on the second screen names the equipped ring behind it">
</p>

<p align="center">
<img src="docs/media/screens/dual_majula.jpg" width="40%" alt="Majula with the HUD on the second screen">
<img src="docs/media/screens/dual_title.jpg" width="40%" alt="The title screen: the game's logo on the second screen">
</p>

## Gallery

<p align="center">
<img src="docs/media/motion/cutscene.gif" width="640" alt="Opening cutscene in motion">
</p>

<p align="center">
<img src="docs/media/screens/01.jpg" width="49%"> <img src="docs/media/screens/02.jpg" width="49%">
<img src="docs/media/screens/04.jpg" width="49%"> <img src="docs/media/screens/05.jpg" width="49%">
</p>

## What you need

- Your own **Dark Souls II: Scholar of the First Sin** for Xbox 360: **disc 1 and disc 2** (disc 2 carries
  Compatibility Pack 4 with the three Crown DLC areas; the game does not start without it).
- An arm64 Android device with Vulkan. **Snapdragon phones need Android 11 or newer:** the Turnip drivers do not load on
  Android 10 or older, and the phone's own driver may crash at the start
  ([#57](https://github.com/Lazaer-YZY/ds2-sotfs-recomp/issues/57)). Snapdragon
  (Adreno 7xx / 8xx) is the tested path; Adreno 6xx works from 0.5.1 (tested on an Adreno 640, players confirm the 650
  and 660). Mali GPUs use Arm's driver (drawn correctly from 0.5.4; slower Mali GPUs need 432p for 30 fps) or PanVK;
  other GPUs use the system driver and are untested. About 8 GB free
  for the game, plus room for one disc image (7.8 GB) while importing it.

## Install

The releases are a beta: playable, with rough edges on some GPUs. Each release is named after its main changes. 1.0
comes once the game has been played through on more devices.

1. **On the device**, download
   [`ds2-sotfs-android-arm64-snapdragon.apk`](https://github.com/Lazaer-YZY/ds2-sotfs-recomp/releases/latest/download/ds2-sotfs-android-arm64-snapdragon.apk)
   from the [latest release](https://github.com/Lazaer-YZY/ds2-sotfs-recomp/releases/latest) and open it to install
   (allow your browser or file manager to install apps when Android asks). The name says what it is made for:
   Snapdragon (Adreno GPU) devices. It also installs on Mali devices (MediaTek Dimensity, Exynos, Tensor) but runs
   much slower there (see the GPU table). Up to 0.5.11 the file was called `ds2-sotfs-android-arm64.apk`; it is the
   same app and updates in place.
2. **Start it** (the icon is called **Dark Souls II**). With no game yet it opens its game-folder page, which lists
   both discs.
3. **Import the discs** from your own disc images (.iso) on the device (internal storage or SD card): tap
   **Import disc 1…** and pick the disc 1 ISO (the game, about 5.5 GB, is extracted), then **Import disc 2…** and pick
   the disc 2 ISO (only its DLC package, 1.2 GB, is copied). The page tells the discs apart by their contents and asks
   for the other one when a disc is done; each ISO can be deleted once it is imported.

   **Or copy from a PC** into the device's internal storage, in `Android/data/com.ds2recomp.android/files/`:

   | From your discs | To the device (`.../files/`) |
   |---|---|
   | everything on disc 1 (`Default.xex`, `GameData...`, `sound`, `movie`, ...) | `game/` (directly, no subfolder) |
   | the one file in disc 2's `content/0000000000000000/FFED2000/FFFFFFFF/` (the DLC package, 1.2 GB) | `dlc/` |

   To unpack a disc image on a PC: `python tools/android/xdvdfs.py <disc.iso> extract <folder>` (Python 3, no other
   dependencies). Windows Explorer can browse `Android/data` on most phones over USB; if it can't, use
   `adb push <folder>/. /sdcard/Android/data/com.ds2recomp.android/files/game/` (and the same for `dlc/`).
4. **Start the game.** The first start installs the DLC package and loads the bundled shader cache at the title screen
   (a minute or two; let it finish, as closing the app during it leaves the DLC half installed until the next start
   redoes it); later starts are quick. The game asks for its "offline" confirmations at boot; that is normal.

Snapdragon (Adreno) devices use the Turnip driver the app ships. From 0.6.2 it renders straight to memory (sysmem) on
every Adreno except the 642 / 642L, 735 and 740, which are confirmed fine in its tiled mode. Other GPUs (Mali, Xclipse, PowerVR) use the device's own Vulkan driver, or PanVK for Mali (GPU
driver page): little tested, and the game may not start. The **MENU** button (top centre), or Back + Start held on a controller, opens the settings in tabs:
Performance (30 / 40 / 60 fps, the performance overlay), Image (render resolution, Fill screen, anti-aliasing, depth
of field), Controls (touch controls and their layout, the Menu button, controller buttons), Second screen, Game
(language, sound buffer, save backups and the sync folder, pause in the background, cheats) and Advanced (GPU driver,
logs, GPU compatibility options); Pause and Quit are at the top. With a controller: d-pad moves, A chooses, B goes back,
Start applies, L1 / R1 switch tabs. Settings marked * apply at the next start (the Menu offers to restart). If the
game crashes, turn on **Debug logging** in Menu → Advanced, reproduce it, then use **Report a problem** (Menu →
Advanced): it saves the
logs in your Download folder and opens an issue form with your phone, GPU and settings filled in; attach the logs file
there. (**Save logs** makes the same zip without opening GitHub.)

You can also build the APK yourself (below).

## Help test

The more devices it is played on, the sooner it gets to 1.0. The quickest way to report is **Menu → Advanced →
Report a problem**, which fills in your phone, GPU and settings and saves the logs to attach. Or open an
[issue](https://github.com/Lazaer-YZY/ds2-sotfs-recomp/issues) with:

- your phone or handheld and its GPU (Adreno, Mali, ...), and the GPU driver (GPU driver page);
- your Menu settings: resolution, Fill screen, frame rate;
- how it runs: fps, where it stutters or crashes, anything that looks wrong (a screenshot helps);
- if something goes wrong, the zip from Menu → Advanced → **Save logs**.

Reports that it simply works are useful too.

## Building from source

Windows, Git Bash, from a path without spaces. The SDK's third-party sources are not in this repository: take them
from the ReXGlue SDK release this port is built on (v0.10.0), keeping this repository's own files in `sdk/thirdparty`:

```bash
git clone https://github.com/rexglue/rexglue-sdk.git ../rexglue-sdk-src
git -C ../rexglue-sdk-src checkout c94f5ebdcb3c9d1a460ca48e04f9758448f8d518   # Release v0.10.0
git -C ../rexglue-sdk-src submodule update --init --recursive
cp -rn ../rexglue-sdk-src/thirdparty/. sdk/thirdparty/
git submodule update --init thirdparty/libadrenotools
```

Then:

```bash
tools/android/extract_game.sh "<disc 1 .7z or .iso>" "<disc 2 .7z or .iso>"
tools/android/build_codegen_host.sh
tools/android/codegen.sh
tools/android/build_android.sh configure build stage apk
```

Toolchain: LLVM, CMake, Ninja, JDK 17, Android SDK and NDK r28.

## Credits

- **[XDASCATX/DS2_switch](https://github.com/XDASCATX/DS2_switch)** (GPL-3.0), a Nintendo Switch port of the same
  release: the game analysis, codegen configuration, the DLC installer and many game fixes, ported here by hand.
- **[ReXGlue SDK](https://github.com/rexglue/rexglue-sdk)** and **[Xenia](https://xenia.jp)**: the recompiler, runtime
  and renderer this builds on.
- **[Lost Odyssey Recomp](https://github.com/freefrank/LostOdysseyRecomp)**: the Android app shell this one grew from.
- **[Mesa Turnip](https://docs.mesa3d.org/drivers/freedreno.html)** and the
  [AdrenoTools](https://github.com/bylaws/libadrenotools) driver loader.
- Notes from [MajulaRecomp](https://github.com/hazevauks/MajulaRecomp) and
  [ds2scholar-nx](https://github.com/KostinKD/ds2scholar-nx).

## License and legal

GPL-3.0 (`LICENSE`), like DS2_switch; third-party code keeps its own licenses (`THIRD_PARTY_NOTICES.md`).
This is an unofficial fan project, not affiliated with or endorsed by FromSoftware, Bandai Namco or Microsoft.
Dark Souls is a trademark of FromSoftware, Inc. / Bandai Namco; Xbox 360 is a trademark of Microsoft. You must own the
game; this repository contains no game files, keys or generated code.
