# Third-party software in Orion

The [Apache 2.0 license](LICENSE) covers Orion's original work. The components below retain their respective terms.

## Compact APK

- The [Termux terminal libraries](terminal/termux/src/main/assets/licenses/termux/NOTICE.txt) include the upstream revision, modifications, Apache 2.0 license and [wcwidth notices](terminal/termux/src/main/assets/licenses/termux/wcwidth.txt).
- The APK includes the [Inter](app/src/main/assets/licenses/inter-OFL.txt) and [JetBrains Mono](app/src/main/assets/licenses/jetbrains_mono-OFL.txt) font licenses and [icon credits](app/src/main/assets/licenses/icon-attribution.txt).
- The Ubuntu 24.04 ARM64 filesystem includes each installed package's notices under `/usr/share/doc/<package>/copyright` and shared license texts in `/usr/share/common-licenses`. The release's `ubuntu-packages.csv` lists binary and source versions and links to the corresponding Ubuntu source packages. Open the source link and download the source descriptor, original tarball and packaging files under **Download files from this release**. [Ubuntu source archive](https://launchpad.net/ubuntu/+source)
- The ARM64 Linux launcher uses Termux builds of [PRoot](https://github.com/termux/termux-packages/tree/master/packages/proot), [libtalloc](https://github.com/termux/termux-packages/tree/master/packages/libtalloc) and [libandroid-shmem](https://github.com/termux/termux-packages/tree/master/packages/libandroid-shmem). The Termux package directories contain build recipes, source locations and patches. [PRoot source](https://github.com/termux/proot)

## Developer checkout

The [xterm.js licenses](terminal/src/main/assets/terminal/) accompany the historical renderer. The agent source submodules and optional developer tools have their own [upstream notices](tools/agents/README.md). See the [runtime notes](README.md#runtime-details) for developer images and build tools.
