# GPU uploads from guest memory the guest's own CPU code cannot access

Status: patches 0026 and 0027 **seen working on the device in one session** (build 41d93b0,
2026-12-27; evidence `compat/evidence/55530825-2026-12-27.txt`). Written 2026-12-27.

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

## Limits
- **No write watch on such pages.** `PhysicalHeap::EnableAccessCallbacks` skips pages whose
  guest access is none ("real access violations are needed there"). With 0026 alone, data
  the game rewrote after its first upload stayed stale; patch 0027 (below) compares
  instead. What remains: a range is compared once per frame at most, so data rewritten
  between two draws of one frame is seen a frame late; texture data and cached converted
  index buffers are refreshed at a swap, so they can be one frame late, and later than that
  while more than the per-frame budget is waiting (the menu capture's data, treated
  entirely as unwatched and stale, took between 8 and 20 frames in the replay test).
- Only the Vulkan shared memory is changed. The D3D12 path (not built for Android) keeps the
  rejection. Other direct readers of guest memory in the GPU code (index buffers in
  `primitive_processor.cc`, the command buffer) never had the check and are unchanged.
- The trace writer still reads through the normal view before the check, as upstream.

## Device result of patch 0026 and what it exposed (2026-12-27)
Tester screenshot of 55530825's dojo after updating (the build is not recorded in a
screenshot; no diagnostics report was sent): both characters are now drawn with their
textures, where the same scene had black bodies before. The same screenshot shows a new
defect: a few very large black triangles stretched across the scene, and part of one
character's clothing missing. Readout in it: 35.6 FPS (1 % low 2.6, ±55.0 ms).

The two captures sent with it are the fixed-moment ones (frame 450: a logo; frame 900: the
main menu), not the dojo. Both replay correctly on lavapipe.

### Reading of the new defect (not confirmed on the device)
Stretched triangles are what a mesh looks like when some of its vertices or indices belong
to other data. That fits the first limit listed below as it stood after 0026: the pages in
question get no write watch, so once uploaded, the GPU's copy was never refreshed. The
title's menu assets (black before 0026) lie in the same inaccessible memory as the dojo's;
a game that reuses that memory for the next scene's meshes leaves the GPU with a mix of
old and new pages. Before 0026 nothing from there was uploaded at all, so this could not
show.

## Change (patch 0027): compare what cannot be watched
- Each upload that includes inaccessible pages (first, last, or — new — any page in
  between, one `QueryRangeAccess` over the range) is recorded with an XXH3-64 hash of the
  guest memory it came from.
- The hash is taken again (a) at the first `RequestRange` touching the range in each
  frame — vertex and index data are requested by every draw, and the guest writes a
  frame's data before issuing its draws — and (b) for ranges nothing requested in the last
  frame (texture data is only requested when a texture is loaded), in turn at every swap,
  up to `ace_gpu_poll_unwatched_kb_per_frame` (default 2048 KB) per frame.
- A range whose hash differs, or which is no longer entirely valid, is dropped from the
  list and invalidated in the shared memory (whose watches tell the texture cache) and in
  the primitive processor — the calls trace playback uses to report a memory write.
- Everything runs on the command processor thread. A hash taken while the guest is still
  writing is simply different again at the next check.
- Cost is bounded by the budget plus the size of the ranges draws request. It is **not
  measured on a phone**; the statistics line (every 600 frames) reports KB and
  microseconds hashed per frame so that it can be.
- This does not depend on why the pages are inaccessible. If the cause turns out to be our
  own bookkeeping (third case in "What the warning records"), fixing that restores real
  watches and makes the comparison idle.

Upstream has a blunter tool for the same class of problem: cvar `clear_memory_page_state`
("Use for 'Team Ninja' Games to fix missing character models") drops the valid state of
every page not written by the GPU at the end of every frame, so all vertex and index data
is uploaded again each frame; it does not make the texture cache reload anything.

## Device data, build 41d93b0 (2026-12-27): why the pages are inaccessible
From `ace360x-diagnostics-20261227-164211.txt`, the 32 page-state lines of patch 0026 and
the statistics lines of patch 0027 (one session of 95 s in the dojo).

- In **all 32** logged uploads the first page is committed, read/write (state 3, protect
  0xB = read, write, write-combine), part of a game allocation, and accessible through the
  0xE0000000 view; the last page is unallocated (state 0, no access in any view).
- Each range starts inside the allocation, exactly at a power-of-two offset that fits a
  base texture level (0x2000 … 0x40000), and runs **1 to 3 pages past the allocation's
  end** (10 distinct shapes, e.g. allocation 0x5D000, range at +0x40000 for 0x20000,
  0x3000 past the end).
- So these are mip chains. The size the emulator derives for a texture's mip data
  (`texture_util::GetGuestTextureLayout`, `mips_total_extent_bytes`, rounded to pages by
  the upload) is up to three pages larger than what the game allocated for it. The numbers
  fit the last, packed mip level: e.g. base 0x40000 (512×512 DXT5), levels 0x10000 +
  0x4000 + 0x4000 + 0x4000, then 0x1000 allocated by the game where the emulator's extent
  reaches 0x4000. Which of the two is right about the bytes actually used was **not
  established**; the game's own allocation is the stronger witness.
- Consequences, in order: (1) upstream rejected the whole upload because of those trailing
  pages → texture never loaded → black (fixed by 0026). (2) With 0026 the trailing pages
  were uploaded and marked valid although they belong to nobody; when the game later gave
  them to another buffer and wrote it, no watch fired and the GPU kept the old bytes for
  the first pages of the new buffer → a few wrong vertices → stretched triangles (0027).
  This is the second case of "What the warning records" in a form not listed there: the
  range is partly allocated.
- Patch 0027 on the device: 31 ranges tracked (1,852 KB), 1,810–1,852 KB hashed per frame
  in 102–116 microseconds per frame, one change found and invalidated in the session. The
  screenshot from that session shows no stretched triangles (one camera position).
- Not done: a narrower remedy that leaves the trailing unallocated pages invalid instead
  of comparing them every frame, and a check of the packed-level extent against the
  console's layout rules. Both would make the comparison unnecessary for this title; at
  about 0.1 ms per frame it is not urgent.

## Tests
See `docs/PROGRESS.md`, session 2026-12-27, for the replay results on Mesa lavapipe.
Not run on a phone at the time of writing.
