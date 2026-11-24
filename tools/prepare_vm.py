"""Create the QEMU boot assets using the pinned Debian cloud image and Android QEMU bundle."""
import argparse
import io
from pathlib import Path
import shutil
import subprocess
import tarfile
import tempfile

import pycdlib

USER_DATA = """#cloud-config
hostname: orion-linux
preserve_hostname: false
manage_etc_hosts: true
disable_root: true
ssh_deletekeys: false
ssh_genkeytypes: []
users: []
write_files:
  - path: /etc/systemd/network/01-orion.network
    content: |
      [Match]
      Driver=virtio_net

      [Network]
      DHCP=ipv4
      DNS=1.1.1.1
      DNS=8.8.8.8

      [DHCPv4]
      UseDNS=no
runcmd:
  - [networkctl, reload]
growpart:
  mode: auto
  devices: ['/']
resize_rootfs: true
"""

def create_seed(output):
    config = {
        "user-data": USER_DATA,
        "meta-data": "instance-id: orion-linux-v1\nlocal-hostname: orion-linux\n",
    }
    iso = pycdlib.PyCdlib()
    iso.new(interchange_level=3, vol_ident="CIDATA", rock_ridge="1.09")
    for name, text in config.items():
        data = text.encode()
        iso.add_fp(io.BytesIO(data), len(data), "/" + name.upper().replace("-", "_") + ";1", rr_name=name)
    iso.write(output)
    iso.close()

def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("qemu_bundle", type=Path)
    cli.add_argument("kernel", type=Path)
    cli.add_argument("initrd", type=Path)
    cli.add_argument("output", type=Path)
    args = cli.parse_args()
    args.output.mkdir(parents=True, exist_ok=True)

    shutil.copyfile(args.qemu_bundle, args.output / "qemu-arm64.tgz")
    create_seed(args.output / "seed.iso")
    with tempfile.TemporaryDirectory() as work:
        work = Path(work)
        # qemu-img stores this relative backing path. The device downloads the disk separately.
        subprocess.run(["qemu-img", "create", "-f", "qcow2", "debian.qcow2", "3G"], cwd=work, check=True)
        subprocess.run(
            ["qemu-img", "create", "-f", "qcow2", "-F", "qcow2", "-b", "debian.qcow2", "work.qcow2", "16G"],
            cwd=work, check=True,
        )
        with tarfile.open(args.output / "debian-boot.tgz", "w:gz", compresslevel=4) as output:
            output.add(args.kernel, arcname="vmlinuz")
            output.add(args.initrd, arcname="initrd")
            output.add(work / "work.qcow2", arcname="work.qcow2")

if __name__ == "__main__":
    main()
