# Lumen sandbox

A small container runtime written in Go (standard library only), and a service that uses it to run
ffmpeg on uploaded videos in an isolated box. Linux only: on Windows, use WSL2.

## What a box is

`lumenbox run` starts one command with:

| Feature | How |
|---|---|
| Its own process tree (the command is PID 1) | `CLONE_NEWPID` |
| Its own hostname | `CLONE_NEWUTS`, `sethostname` |
| No network at all (unless `--network`) | `CLONE_NEWNET` |
| Its own mounts and its own root directory | `CLONE_NEWNS`, `pivot_root`, the old root is unmounted |
| A read-only root, a writable `/tmp`, a minimal `/dev`, `/proc` | `mount` flags |
| A host directory shown inside (`--bind host:target[:ro]`) | bind mounts |
| Limits on memory, processes and CPU | cgroups v2 (`memory.max`, `pids.max`, `cpu.max`) |
| A time limit | the box's PID 1 is killed, and the kernel kills everything in the box with it |
| No special privileges | every capability dropped, `no_new_privs`, runs as `nobody` |

The command's first process waits on a pipe until the cgroup limits are in place, so it can never run
for a moment without them.

## Set it up (WSL2, Ubuntu)

Check that WSL has cgroup v2 (it should say `cgroup2fs`):

    stat -fc %T /sys/fs/cgroup

Install Go 1.22 or newer (Ubuntu's own package may be older):

    sudo snap install go --classic

Build both programs, from the `sandbox` folder (in WSL your Windows folder is under `/mnt/c/Users/<you>/...`):

    go build -o bin/lumenbox ./cmd/lumenbox && go build -o bin/lumenboxd ./cmd/lumenboxd

Check that this computer does everything the runtime promises (needs root):

    sudo ./bin/lumenbox selftest

Every line should say PASS. A SKIP means cgroup v2 limits are not available and says why.

Run the unit tests:

    CGO_ENABLED=0 go test ./... 

(some tests need root: `sudo env "PATH=$PATH" CGO_ENABLED=0 go test ./...`).

## Run ffmpeg jobs for the app

Build the root file system (a small Alpine Linux with ffmpeg; Docker is used only to download it):

    ./scripts/make-ffmpeg-rootfs.sh

Start the service (it needs root, and a secret of at least 16 characters that the backend must also have):

    export LUMENBOX_TOKEN=choose-a-long-random-secret
    sudo -E ./bin/lumenboxd

In the Windows Command Prompt where the backend runs (same secret, no spaces around `=`):

    set LUMENBOX_TOKEN=choose-a-long-random-secret
    mvn spring-boot:run "-Dspring-boot.run.arguments=--clearfeed.sandbox.url=http://127.0.0.1:7070"

Upload a video: the "process" step in "What happened to this upload" now ran inside a box.

## Try a box by hand

    sudo ./bin/lumenbox run --rootfs /var/lib/lumenbox/ffmpeg-rootfs --memory 256M --pids 64 --timeout 20s -- sh -c 'echo $$; hostname; ls /; ps'

## Limits

No system-call filter (seccomp) and no user namespace, so a bug in the kernel or a mistake in this code
could let a command out. Boxes run as root on the host with their privileges dropped. This is a learning
project and a strong first layer, not a replacement for a hardened runtime.
