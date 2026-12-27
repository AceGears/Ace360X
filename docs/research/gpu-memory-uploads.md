# GPU uploads from guest memory the guest's own CPU code cannot access

Status: **Implemented (unverified on device)** — patch 0026. Written 2026-12-27.

## Symptom
55530825 (Naruto: The Broken Bond) on the tester's phone: characters' bodies, some heads,
foreground buildings and tree leaves are drawn black or not at all. The shapes are right; the
surfaces are black. Seen in every session since 2026-11-23, again on 2026-12-27.

## Evidence in hand before the change
1. Diagnostics 20261123-182246: 2,807 log lines "Vulkan shared memory: Invalid upload range",
   and they are only **22 distinct ranges** (2 to 96 pages of 4 KB each, guest physical
   0x18C4A000–0x1C0E8000), each rejected again every frame (78–314 times in the part of the
   log that survived). Sizes such as 32, 64, 128 and 384 KB fit textures.
2. A frame capture of this game's menu, replayed **on the same phone and driver**, draws the
   buildings and trees with their textures (compat/evidence/55530825-2026-11-23.txt). The
   replayer allocates all of guest physical memory first, so nothing is rejected there. Live
   play of the title screen and menu (the same scene) shows the foreground buildings black
   and the trees without leaves (tester screenshots 2026-11-23 and 2026-12-27). Shaders,
   pipelines and the driver are the same in both; what differs is whether uploads are allowed.
3. Upstream writes each range to the trace before the check, so a capture taken while ranges
   are being rejected still holds their bytes. The menu capture replaying with correct
   textures fits that, but whether ranges were being rejected at the moment of that capture
   was not recorded, so this is support, not proof.

This points at the rejections as the cause of the black surfaces. It is **not confirmed on
the device**: the per-game option that would have tested it was never switched on in a
session we have a report from.

Not known yet: why the guest's page tables mark those pages inaccessible (released by the
game and still used, or protected). Patch 0026 logs what is needed to tell (below).

## Upstream code path (xenia-canary 28bc50db)
- `gpu/vulkan/vulkan_shared_memory.cc`, `VulkanSharedMemory::UploadRanges`: for each range to
  upload, asks `memory().GetPhysicalHeap()->QueryRangeAccess()` for the first and the last
  page. If either is `kNoAccess` it logs "Invalid upload range", fails the whole request and
  uploads nothing. The texture or vertex data that needed the range is then missing, and the
  request is repeated on every later use. `gpu/d3d12/d3d12_shared_memory.cc` has the same
  check.
- `memory.cc`, `BaseHeap::QueryRangeAccess`: `kNoAccess` when a page is not committed in the
  heap's page table or its protection has no read bit. This is the guest-visible state of the
  page, not whether the host can read it.
- cvar `gpu_allow_invalid_upload_range` ("Allows games to read data from pages that are marked
  as no access", default off) skips the check and copies through the normal physical view.
- Why the check exists: `heaps_.physical` is a `BaseHeap` over the host view at
  `physical_membase_`, and `BaseHeap::Protect` applies the guest's protection to that host
  view (`xe::memory::Protect`). After a guest "no access" protect, a host read through
  `TranslatePhysical` faults. The check avoids that crash by not reading.
- Upstream's own notes point the same way as our finding: `BaseHeap::Release` — "figure out
  why games are using memory after releasing it. It's possible this is some virtual/physical
  stuff where the GPU still can access it"; `Memory::AccessViolationCallback` — access via
  `physical_membase_` "is special, when need to bypass everything".

## What the console does
Page protection and commit state belong to the CPU's address translation. The GPU addresses
RAM by physical address; texture and vertex fetch constants hold physical addresses. A page
the game has protected against its own CPU code, or handed back to the kernel, is still RAM
the GPU reads. Rejecting the upload is therefore a host-safety measure, not console
behaviour, and it costs the picture.

## Change (patch 0026)
- `Memory` maps a **second, read-only host view** of guest physical memory
  (`physical_readonly_membase()`), at an address the host chooses, 512 MB of address space,
  no extra RAM (same shared mapping). Nothing ever calls `Protect` on it, so guest
  protection, decommit and release cannot make a read through it fault.
- `VulkanSharedMemory::UploadRanges` copies from that view. The first/last-page check stays,
  but an inaccessible page now produces a warning with details instead of a rejection.
- cvar `ace_gpu_read_inaccessible_pages` (default true). `false` restores upstream's
  behaviour exactly (normal view, rejection), for comparison.
- If the view cannot be mapped, behaviour is upstream's.
- The per-game option "Missing graphics fix" (`gpu_allow_invalid_upload_range`) is removed
  from the app: the default now does what it did, without its crash risk.

### What the warning records
For the first 32 such uploads, then every 4096th: the range, and for its first and last page
the parent physical heap's state, protection and allocation (base+size), plus the access the
three guest views of that page report (0xA0000000 64 KB pages, 0xC0000000 16 MB pages,
0xE0000000 4 KB pages; 0 none, 1 read-only, 3 read/write). That separates:
- state 0 everywhere → memory the game released (or never allocated through a call we track);
- committed with protect lacking read → the game protected it;
- accessible in a guest view but not in the parent heap → our bookkeeping disagrees with
  itself (an emulator bug to fix in `memory.cc`).

## Limits (known, not solved here)
- **No write watch on such pages.** `PhysicalHeap::EnableAccessCallbacks` skips pages whose
  guest access is none ("real access violations are needed there"). If the game writes new
  data into a range after it was uploaded, the GPU copy is not refreshed. Static textures are
  unaffected; data rewritten in place would go stale.
- Only the Vulkan shared memory is changed. The D3D12 path (not built for Android) keeps the
  rejection. Other direct readers of guest memory in the GPU code (index buffers in
  `primitive_processor.cc`, the command buffer) never had the check and are unchanged.
- The trace writer still reads through the normal view before the check, as upstream.

## Tests
See `docs/PROGRESS.md`, session 2026-12-27, for the replay results on Mesa lavapipe.
Not run on a phone at the time of writing.
