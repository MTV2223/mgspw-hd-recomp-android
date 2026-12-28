#include "blackbox.h"

#include <algorithm>
#include <atomic>
#include <cerrno>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <ctime>
#include <string>
#include <vector>

#include <dirent.h>
#include <fcntl.h>
#include <link.h>
#include <signal.h>
#include <sys/mman.h>
#include <sys/prctl.h>
#include <sys/ptrace.h>
#include <sys/syscall.h>
#include <sys/uio.h>
#include <sys/user.h>
#include <sys/wait.h>
#include <elf.h>
#include <ucontext.h>
#include <unistd.h>

namespace blackbox {
namespace {

constexpr uint32_t kFrames = 16;

struct Event {
  std::atomic<uint64_t> sequence;  // written last, 0 while the entry is being filled
  uint64_t time_ns;
  int32_t thread;
  int32_t signal;
  int32_t code;
  /**
   * 1: the handlers run. 2: they returned and the thread goes on.
   * 10: the watcher saw the signal, and a handler takes it. 11: no handler will. 12: thread exit,
   * with the exit status in code.
   */
  std::atomic<uint32_t> stage;
  uint64_t address, pc, lr, sp, fp, mask, alt_stack, alt_size, handler_sp;
  uint64_t registers[31];
  uint64_t frames[kFrames];
  char name[16];
};

constexpr size_t kTextSize = 256 * 1024;
constexpr size_t kEvents = 2048;
constexpr size_t kWatched = 512;
constexpr size_t kExits = 256;

struct File {
  char magic[8];
  uint64_t event_size, event_count, text_size;
  std::atomic<uint64_t> next;
  std::atomic<uint64_t> watched;
  std::atomic<uint64_t> exits;
  /** 0 until the watcher is ready, then 1 plus the number of threads, or minus an error number. */
  std::atomic<int64_t> watcher;
  uint64_t reserved[8];
  char text[kTextSize];  // modules, then notes
  Event events[kEvents];
  Event watched_events[kWatched];
  Event exit_events[kExits];
};

File* g_file = nullptr;
std::atomic<size_t> g_notes_used{0};
constexpr size_t kModulesSize = 64 * 1024;

// The kernel's own layout. libc and ART put wrappers around sigaction, and this goes below them.
struct KernelAction {
  void (*handler)(int, siginfo_t*, void*);
  unsigned long flags;
#if defined(__x86_64__)
  void (*restorer)();
#else
  void (*restorer)();
#endif
  uint64_t mask;
};
KernelAction g_previous[NSIG];

bool SafeRead(uint64_t address, void* out, size_t size) {
  iovec local = {out, size};
  iovec remote = {reinterpret_cast<void*>(address), size};
  return syscall(SYS_process_vm_readv, static_cast<int>(syscall(SYS_getpid)), &local, 1UL, &remote,
                 1UL, 0UL) == static_cast<long>(size);
}

void OnSignal(int signal, siginfo_t* info, void* context) {
  const int saved_errno = errno;
  auto* user = static_cast<ucontext_t*>(context);
  const auto& machine = user->uc_mcontext;
  const uint64_t number = g_file->next.fetch_add(1) + 1;
  Event& event = g_file->events[number % kEvents];
  event.sequence.store(0);
  event.stage.store(1);
  timespec now = {};
  clock_gettime(CLOCK_REALTIME, &now);
  event.time_ns = static_cast<uint64_t>(now.tv_sec) * 1000000000u + static_cast<uint64_t>(now.tv_nsec);
  event.thread = static_cast<int>(syscall(SYS_gettid));
  event.signal = signal;
  event.code = info->si_code;
  event.address = reinterpret_cast<uint64_t>(info->si_addr);
#if defined(__aarch64__)
  event.pc = machine.pc;
  event.lr = machine.regs[30];
  event.sp = machine.sp;
  event.fp = machine.regs[29];
  std::memcpy(event.registers, machine.regs, sizeof(event.registers));
#else
  event.pc = static_cast<uint64_t>(machine.gregs[REG_RIP]);
  event.lr = 0;
  event.sp = static_cast<uint64_t>(machine.gregs[REG_RSP]);
  event.fp = static_cast<uint64_t>(machine.gregs[REG_RBP]);
  std::memset(event.registers, 0, sizeof(event.registers));
  std::memcpy(event.registers, machine.gregs, sizeof(uint64_t) * 16);
#endif
  std::memcpy(&event.mask, &user->uc_sigmask, sizeof(event.mask));
  event.alt_stack = reinterpret_cast<uint64_t>(user->uc_stack.ss_sp);
  event.alt_size = user->uc_stack.ss_size;
  event.handler_sp = reinterpret_cast<uint64_t>(__builtin_frame_address(0));
  std::memset(event.name, 0, sizeof(event.name));
  std::memset(event.frames, 0, sizeof(event.frames));
  event.sequence.store(number);  // enough to find the place even if the rest fails

  char path[48];
  std::snprintf(path, sizeof(path), "/proc/self/task/%d/comm", event.thread);
  if (const int file = open(path, O_RDONLY | O_CLOEXEC); file >= 0) {
    (void)!read(file, event.name, sizeof(event.name) - 1);
    close(file);
  }
  uint64_t frame = event.fp;
  for (uint32_t i = 0; i < kFrames && frame; ++i) {
    uint64_t pair[2];
    if (!SafeRead(frame, pair, sizeof(pair))) {
      break;
    }
    event.frames[i] = pair[1];
    if (pair[0] <= frame) {
      break;
    }
    frame = pair[0];
  }

  const KernelAction& previous = g_previous[signal];
  errno = saved_errno;
  const auto handler = reinterpret_cast<uintptr_t>(previous.handler);
  if (handler > 1) {
    previous.handler(signal, info, context);
  } else {
    KernelAction action = previous;
    action.handler = nullptr;  // SIG_DFL. Returning runs into the same fault again and dies of it.
    syscall(SYS_rt_sigaction, signal, &action, nullptr, sizeof(uint64_t));
    if (info->si_code <= 0) {  // sent, not caused by an instruction
      syscall(SYS_tgkill, static_cast<int>(syscall(SYS_getpid)), event.thread, signal);
    }
  }
  if (event.sequence.load() == number) {
    event.stage.store(2);
  }
}

void Note(const char* text) {
  const size_t length = std::strlen(text);
  const size_t at = g_notes_used.fetch_add(length);
  if (kModulesSize + at + length < kTextSize) {
    std::memcpy(g_file->text + kModulesSize + at, text, length);
  }
}

// The watcher: a child process that traces this one. The kernel tells it about every signal and every
// thread exit, also when it kills the process without calling a handler.

bool ReadFrom(pid_t process, uint64_t address, void* out, size_t size) {
  iovec local = {out, size};
  iovec remote = {reinterpret_cast<void*>(address), size};
  return process_vm_readv(process, &local, 1, &remote, 1, 0) == static_cast<ssize_t>(size);
}

uint64_t ReadStatusMask(pid_t process, pid_t thread, const char* key) {
  char path[64], text[4096];
  std::snprintf(path, sizeof(path), "/proc/%d/task/%d/status", process, thread);
  const int file = open(path, O_RDONLY | O_CLOEXEC);
  if (file < 0) {
    return 0;
  }
  const ssize_t size = read(file, text, sizeof(text) - 1);
  close(file);
  text[std::max<ssize_t>(size, 0)] = 0;
  const char* found = std::strstr(text, key);
  return found ? std::strtoull(found + std::strlen(key), nullptr, 16) : 0;
}

void Describe(pid_t process, pid_t thread, Event& event) {
  timespec now = {};
  clock_gettime(CLOCK_REALTIME, &now);
  event.time_ns = static_cast<uint64_t>(now.tv_sec) * 1000000000u + static_cast<uint64_t>(now.tv_nsec);
  event.thread = thread;
  user_regs_struct registers = {};
  iovec area = {&registers, sizeof(registers)};
  ptrace(PTRACE_GETREGSET, thread, reinterpret_cast<void*>(NT_PRSTATUS), &area);
  std::memset(event.registers, 0, sizeof(event.registers));
#if defined(__aarch64__)
  event.pc = registers.pc;
  event.lr = registers.regs[30];
  event.sp = registers.sp;
  event.fp = registers.regs[29];
  std::memcpy(event.registers, registers.regs, sizeof(event.registers));
#else
  event.pc = registers.rip;
  event.lr = 0;
  event.sp = registers.rsp;
  event.fp = registers.rbp;
#endif
  event.mask = 0;
  ptrace(static_cast<decltype(PTRACE_CONT)>(0x420a /* PTRACE_GETSIGMASK */), thread,
         reinterpret_cast<void*>(sizeof(event.mask)), &event.mask);
  event.alt_stack = event.alt_size = event.handler_sp = 0;
  std::memset(event.name, 0, sizeof(event.name));
  char path[64];
  std::snprintf(path, sizeof(path), "/proc/%d/task/%d/comm", process, thread);
  if (const int file = open(path, O_RDONLY | O_CLOEXEC); file >= 0) {
    (void)!read(file, event.name, sizeof(event.name) - 1);
    close(file);
  }
  std::memset(event.frames, 0, sizeof(event.frames));
  uint64_t frame = event.fp;
  for (uint32_t i = 0; i < kFrames && frame; ++i) {
    uint64_t pair[2];
    if (!ReadFrom(process, frame, pair, sizeof(pair))) {
      break;
    }
    event.frames[i] = pair[1];
    if (pair[0] <= frame) {
      break;
    }
    frame = pair[0];
  }
}

void CopyFile(const char* from, const char* to) {
  const int in = open(from, O_RDONLY | O_CLOEXEC);
  const int out = open(to, O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, 0600);
  char block[16384];
  ssize_t size;
  while (in >= 0 && out >= 0 && (size = read(in, block, sizeof(block))) > 0) {
    (void)!write(out, block, static_cast<size_t>(size));
  }
  close(in);
  close(out);
}

[[noreturn]] void Watch(pid_t process, const char* maps_copy) {
  prctl(PR_SET_NAME, "mgs2 watcher");
  for (int signal = 1; signal < 32; ++signal) {
    KernelAction action = {};
    syscall(SYS_rt_sigaction, signal, &action, nullptr, sizeof(uint64_t));
  }
  char path[64];
  std::snprintf(path, sizeof(path), "/proc/%d/task", process);
  constexpr long kOptions = PTRACE_O_TRACECLONE | PTRACE_O_TRACEEXIT;
  int64_t threads = 0;
  for (bool more = true; more;) {  // threads may start meanwhile
    more = false;
    DIR* tasks = opendir(path);
    while (const dirent* entry = tasks ? readdir(tasks) : nullptr) {
      const pid_t thread = std::atoi(entry->d_name);
      if (thread <= 0) {
        continue;
      }
      if (ptrace(PTRACE_SEIZE, thread, nullptr, reinterpret_cast<void*>(kOptions)) == 0) {
        ++threads;
        more = true;
      } else if (threads == 0) {
        g_file->watcher.store(-errno);
        _exit(1);
      }
    }
    if (tasks) {
      closedir(tasks);
    }
  }
  g_file->watcher.store(1 + threads);

  for (;;) {
    int status = 0;
    const pid_t thread = waitpid(-1, &status, __WALL);
    if (thread < 0) {
      if (errno == EINTR) {
        continue;
      }
      _exit(0);  // all of them are gone
    }
    if (!WIFSTOPPED(status)) {
      continue;
    }
    const int signal = WSTOPSIG(status);
    const int stop = status >> 16;
    if (stop == PTRACE_EVENT_EXIT) {
      const uint64_t number = g_file->exits.fetch_add(1) + 1;
      if (number <= kExits) {
        Event& event = g_file->exit_events[number - 1];
        unsigned long code = 0;
        ptrace(PTRACE_GETEVENTMSG, thread, nullptr, &code);
        Describe(process, thread, event);
        event.signal = static_cast<int32_t>(code & 0x7f);
        event.code = static_cast<int32_t>(code);
        event.stage.store(12);
        event.sequence.store(number);
      }
      ptrace(PTRACE_CONT, thread, nullptr, nullptr);
      continue;
    }
    if (stop == PTRACE_EVENT_STOP) {
      const bool group_stop =
          signal == SIGSTOP || signal == SIGTSTP || signal == SIGTTIN || signal == SIGTTOU;
      ptrace(group_stop ? PTRACE_LISTEN : PTRACE_CONT, thread, nullptr, nullptr);
      continue;
    }
    if (stop != 0) {
      ptrace(PTRACE_CONT, thread, nullptr, nullptr);
      continue;
    }
    if (signal == SIGSEGV || signal == SIGBUS || signal == SIGILL || signal == SIGFPE ||
        signal == SIGTRAP || signal == SIGABRT || signal == SIGSYS || signal == SIGKILL) {
      const uint64_t number = g_file->watched.fetch_add(1) + 1;
      Event& event = g_file->watched_events[number % kWatched];
      event.sequence.store(0);
      siginfo_t info = {};
      ptrace(PTRACE_GETSIGINFO, thread, nullptr, &info);
      Describe(process, thread, event);
      event.signal = signal;
      event.code = info.si_code;
      event.address = reinterpret_cast<uint64_t>(info.si_addr);
      const bool handled = ReadStatusMask(process, thread, "SigCgt:") >> (signal - 1) & 1;
      event.stage.store(handled ? 10 : 11);
      event.sequence.store(number);
      if (!handled) {
        std::snprintf(path, sizeof(path), "/proc/%d/maps", process);
        CopyFile(path, maps_copy);
      }
    }
    ptrace(PTRACE_CONT, thread, nullptr, reinterpret_cast<void*>(static_cast<long>(signal)));
  }
}

void StartWatcher(const std::string& maps_copy) {
  const pid_t process = getpid();
  prctl(PR_SET_DUMPABLE, 1);
  prctl(PR_SET_PTRACER, PR_SET_PTRACER_ANY);
  const pid_t child = fork();
  if (child == 0) {
    Watch(process, maps_copy.c_str());
  }
  for (int i = 0; i < 200 && child > 0 && g_file->watcher.load() == 0; ++i) {
    usleep(5000);
  }
  char note[96];
  std::snprintf(note, sizeof(note), "watcher %d: %lld\n", child,
                static_cast<long long>(g_file->watcher.load()));
  Note(note);
}

}  // namespace

void Install(const std::filesystem::path& folder) {
  std::error_code ignored;
  std::filesystem::create_directories(folder, ignored);
  std::vector<std::filesystem::path> old;
  for (std::filesystem::directory_iterator it(folder, ignored), end; !ignored && it != end;
       it.increment(ignored)) {
    old.push_back(it->path());
  }
  std::ranges::sort(old);
  for (size_t i = 0; i + 9 < old.size(); ++i) {
    std::filesystem::remove(old[i], ignored);
  }
  const auto path = folder / ("blackbox-" + std::to_string(std::time(nullptr)) + ".bin");
  const int file = open(path.c_str(), O_RDWR | O_CREAT | O_TRUNC | O_CLOEXEC, 0600);
  if (file < 0 || ftruncate(file, sizeof(File)) != 0) {
    return;
  }
  void* mapped = mmap(nullptr, sizeof(File), PROT_READ | PROT_WRITE, MAP_SHARED, file, 0);
  close(file);
  if (mapped == MAP_FAILED) {
    return;
  }
  g_file = static_cast<File*>(mapped);
  std::memcpy(g_file->magic, "MGS2BBX1", 8);
  g_file->event_size = sizeof(Event);
  g_file->event_count = kEvents;
  g_file->text_size = kTextSize;
  Refresh();
  char note[160];
  std::snprintf(note, sizeof(note), "process %d, page %ld\n", getpid(), sysconf(_SC_PAGESIZE));
  Note(note);
  for (const int signal : {SIGSEGV, SIGBUS, SIGILL, SIGFPE, SIGTRAP, SIGABRT, SIGSYS}) {
    KernelAction previous = {};
    if (syscall(SYS_rt_sigaction, signal, nullptr, &previous, sizeof(uint64_t)) != 0) {
      continue;
    }
    g_previous[signal] = previous;
    KernelAction action = previous;
    action.handler = &OnSignal;
    // Open to a second fault, so that a fault inside the other handlers is recorded as well.
    action.flags = previous.flags | SA_SIGINFO | SA_ONSTACK | SA_NODEFER;
    if (syscall(SYS_rt_sigaction, signal, &action, nullptr, sizeof(uint64_t)) == 0) {
      std::snprintf(note, sizeof(note), "signal %d: previous handler %p flags %#lx mask %#llx\n",
                    signal, reinterpret_cast<void*>(previous.handler), previous.flags,
                    static_cast<unsigned long long>(previous.mask));
      Note(note);
    }
  }
  StartWatcher(path.string() + ".maps");
}

void Refresh() {
  if (!g_file) {
    return;
  }
  std::string modules;
  dl_iterate_phdr(
      [](dl_phdr_info* info, size_t, void* out) {
        for (int i = 0; i < info->dlpi_phnum; ++i) {
          const auto& header = info->dlpi_phdr[i];
          if (header.p_type == PT_LOAD && (header.p_flags & PF_X)) {
            char line[256];
            std::snprintf(line, sizeof(line), "%llx %llx %llx %s\n",
                          static_cast<unsigned long long>(info->dlpi_addr + header.p_vaddr),
                          static_cast<unsigned long long>(info->dlpi_addr + header.p_vaddr +
                                                          header.p_memsz),
                          static_cast<unsigned long long>(info->dlpi_addr),
                          info->dlpi_name && *info->dlpi_name ? info->dlpi_name : "main");
            *static_cast<std::string*>(out) += line;
          }
        }
        return 0;
      },
      &modules);
  modules.resize(std::min(modules.size(), kModulesSize - 1));
  std::memcpy(g_file->text, modules.c_str(), modules.size() + 1);

  // A fault in a thread that blocks the signal kills the process with no handler called.
  DIR* tasks = opendir("/proc/self/task");
  if (!tasks) {
    return;
  }
  while (const dirent* entry = readdir(tasks)) {
    if (entry->d_name[0] == '.') {
      continue;
    }
    FILE* status = std::fopen((std::string("/proc/self/task/") + entry->d_name + "/status").c_str(), "re");
    if (!status) {
      continue;
    }
    char line[256], name[64] = "";
    while (std::fgets(line, sizeof(line), status)) {
      unsigned long long blocked = 0;
      if (!std::strncmp(line, "Name:", 5)) {
        std::snprintf(name, sizeof(name), "%.40s", line + 6);
        name[std::strcspn(name, "\n")] = 0;
      } else if (std::sscanf(line, "SigBlk: %llx", &blocked) == 1 &&
                 (blocked & (1ull << (SIGSEGV - 1)))) {
        char note[160];
        std::snprintf(note, sizeof(note), "%lld: thread %s '%s' blocks SIGSEGV, mask %llx\n",
                      static_cast<long long>(std::time(nullptr)), entry->d_name, name, blocked);
        Note(note);
      }
    }
    std::fclose(status);
  }
  closedir(tasks);
}

}  // namespace blackbox
