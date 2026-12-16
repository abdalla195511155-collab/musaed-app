"""The Python that a run_python call executes inside the app.

Kotlin calls run(code, workdir, ...) once per call and gets back a single JSON string: what the
script printed, what it wrote to stderr, the traceback if it failed, and how long it took. The
documents never travel through this channel: the model reads the counts and sums it chose to
print, the way a person reads a terminal.

The rules are enforced here, because Kotlin cannot reach inside a running interpreter:

  * stdout and stderr are captured and capped, so a loop that prints forever cannot flood the
    model's context;
  * the working directory is the run folder, and the conversation's files are already copied into
    inputs/ when the script starts;
  * anything written to outputs/ is collected by Kotlin and lands in the app's Files as an
    artifact, so a workbook the script writes is a real file the user can open;
  * a trace hook stops the script once it passes its time limit (a script stuck inside a C call
    cannot be stopped this way, so Kotlin also holds an outer bound and says so);
  * sockets refuse to connect unless the user allowed network for this one call.

`import musaed` inside the script gives the file helpers, and the banner printed before the
script names the files and the outputs folder, so the model can see what it has to work with.
"""

import io
import json
import os
import sys
import time
import traceback
import types

# How often the traced script looks at the clock. Only the model's own lines are traced (see
# _watch), so this is a check every few hundred of its own statements, not of a library's.
_TRACE_EVERY = 50


class _Capture(io.TextIOBase):
    """A stdout that keeps the first `limit` characters and counts the rest as dropped."""

    def __init__(self, limit):
        self.limit = max(0, int(limit))
        self.parts = []
        self.size = 0
        self.dropped = 0

    def writable(self):
        return True

    def write(self, text):
        if not isinstance(text, str):
            text = str(text)
        room = self.limit - self.size
        if room <= 0:
            self.dropped += len(text)
            return len(text)
        if len(text) > room:
            self.parts.append(text[:room])
            self.size = self.limit
            self.dropped += len(text) - room
        else:
            self.parts.append(text)
            self.size += len(text)
        return len(text)

    def flush(self):
        return None

    def isatty(self):
        return False

    def getvalue(self):
        return "".join(self.parts)


class _NoStdin(io.TextIOBase):
    """There is no keyboard here: asking for input fails loudly instead of hanging."""

    def readable(self):
        return False

    def read(self, *args):
        raise OSError("this sandbox has no stdin: read the files in inputs/ instead of asking for input")

    def readline(self, *args):
        raise OSError("this sandbox has no stdin: read the files in inputs/ instead of asking for input")


def _network(allowed):
    """Close the sockets, or put them back the way they were when the call allowed network."""
    import socket

    if not hasattr(socket, "_musaed_real"):
        socket._musaed_real = (
            socket.socket.connect,
            socket.socket.connect_ex,
            socket.create_connection,
            socket.getaddrinfo,
        )
    real = socket._musaed_real
    if allowed:
        (socket.socket.connect, socket.socket.connect_ex,
         socket.create_connection, socket.getaddrinfo) = real
        return

    def denied(*args, **kwargs):
        raise OSError(
            "network is off in this sandbox: run_python has no internet unless the user allowed it"
        )

    socket.socket.connect = denied
    socket.socket.connect_ex = denied
    socket.create_connection = denied
    socket.getaddrinfo = denied


def _watch(deadline):
    """Stop the script once it passes its deadline, without slowing down the libraries it uses.

    Tracing every line of every frame costs about nine times the run time of the same work
    (measured on the 63-page statement: 90.9 s against 10.2 s), which would make the tool useless
    for exactly the documents it exists for. So only the model's own script is traced: a runaway
    `while True` it wrote is caught on the next line, while pdfplumber and pandas run untraced at
    full speed. A hang inside a C call is caught by the outer bound in Kotlin instead.
    """
    state = {"n": 0}

    def local(frame, event, arg):
        state["n"] += 1
        if state["n"] % _TRACE_EVERY == 0 and time.monotonic() > deadline:
            raise TimeoutError("the run passed its time limit and was stopped")
        return local

    def hook(frame, event, arg):
        if event != "call":
            return None
        if frame.f_code.co_filename != "<run_python>":
            return None
        return local

    return hook


def _inputs(inputs_dir):
    """Every file Kotlin copied in, as plain dicts so the model can print them as JSON."""
    found = []
    if not os.path.isdir(inputs_dir):
        return found
    for name in sorted(os.listdir(inputs_dir)):
        path = os.path.join(inputs_dir, name)
        if os.path.isfile(path):
            found.append({"name": name, "path": path, "bytes": os.path.getsize(path)})
    return found


def _module(inputs_dir, outputs_dir, files):
    """The `musaed` helper module: where the files are, and how to write an output."""
    mod = types.ModuleType("musaed")
    mod.__doc__ = (
        "The files of this conversation. musaed.inputs is a list of dicts with name, path and "
        "bytes; musaed.path(name) gives a file's path; musaed.read(name) returns its bytes; "
        "musaed.save(name, data) writes a file into outputs/ so it becomes a downloadable file."
    )
    mod.inputs_dir = inputs_dir
    mod.outputs_dir = outputs_dir
    mod.inputs = files

    def path(name):
        wanted = str(name)
        for item in files:
            if item["name"] == wanted:
                return item["path"]
        candidate = os.path.join(inputs_dir, os.path.basename(wanted))
        if os.path.isfile(candidate):
            return candidate
        raise FileNotFoundError(
            "no input called %r; the inputs are: %s" % (wanted, ", ".join(f["name"] for f in files) or "none")
        )

    def read(name):
        with open(path(name), "rb") as handle:
            return handle.read()

    def save(name, data):
        target = os.path.join(outputs_dir, os.path.basename(str(name)))
        mode = "wb" if isinstance(data, (bytes, bytearray)) else "w"
        if mode == "w":
            with open(target, mode, encoding="utf-8") as handle:
                handle.write(str(data))
        else:
            with open(target, mode) as handle:
                handle.write(data)
        return target

    mod.path = path
    mod.read = read
    mod.save = save
    return mod


def _libraries():
    """The packages this build actually carries, as the running interpreter sees them.

    The tool description names them too, written at build time from the same list the pip installs
    use. This is the same fact read from Python itself, so a build that lost a wheel says so at the
    top of the run instead of at the import that failed, and the versions are the real ones.
    """
    try:
        import importlib.metadata as metadata
        found = set()
        for dist in metadata.distributions():
            name = (getattr(dist, "metadata", None) or {}).get("Name") or ""
            if not name or name.lower().startswith("chaquopy-"):
                continue
            found.add("%s %s" % (name, dist.version))
        return sorted(found, key=str.lower)
    except Exception:
        return []


def _summary(files):
    lines = []
    libraries = _libraries()
    if libraries:
        lines.append("libraries: %s" % ", ".join(libraries))
    if not files:
        lines.append("inputs: none. The conversation has no files yet.")
    else:
        lines.append("inputs: %d file(s) in inputs/" % len(files))
        for item in files:
            lines.append("  %s (%d bytes)" % (item["name"], item["bytes"]))
    lines.append(
        "outputs: this folder starts empty on every call and holds nothing from an earlier one; "
        "write here and the files become downloadable files."
    )
    return "\n".join(lines)


def _first_line(text):
    lines = (text or "").strip().splitlines()
    return lines[0].strip() if lines else ""


def _cause(failure, workdir, files):
    """One line that names what actually went wrong, for a model that has to decide what next.

    A traceback is six frames of the same story, and a model that reads it re-reads it on the next
    attempt: on a real turn that meant the same failing script written twelve, seven and four
    times until the round budget ran out. The cause is known here, where the run folder and the
    mounted files are known, so it is said here in one line: which path was missing, where the
    working directory actually is, and which files inputs/ really holds.
    """
    available = ", ".join(item["name"] for item in files) if files else "none"
    kind = type(failure).__name__
    if isinstance(failure, FileNotFoundError):
        missing = getattr(failure, "filename", None) or _first_line(str(failure))
        return (
            "FileNotFoundError: %s is not there. The working directory is the run folder, and "
            "inputs/ holds: %s. Use musaed.path(\"<name>\") for a file of this conversation "
            "instead of building a path." % (missing, available)
        )
    if isinstance(failure, (IsADirectoryError, NotADirectoryError, PermissionError)):
        return "%s: %s. inputs/ holds: %s." % (kind, _first_line(str(failure)), available)
    if isinstance(failure, KeyError):
        return (
            "KeyError: %s is not a column or key in what you opened. Print the header row or the "
            "sheet names first and use one of those." % _first_line(str(failure))
        )
    if isinstance(failure, IndexError):
        return "IndexError: %s - a row, column or sheet number is out of range." % _first_line(str(failure))
    if isinstance(failure, ImportError):
        return (
            "ImportError: %s. Installed: openpyxl, pdfplumber, pandas, numpy, Pillow."
            % _first_line(str(failure))
        )
    if isinstance(failure, TimeoutError):
        return "TimeoutError: the script hit its time limit; do less work in one call."
    return "%s: %s" % (kind, _first_line(str(failure)) or "no message")


def run(code, workdir, deadline_ms=60000, max_output_chars=20000, allow_network=False):
    """Run one script and answer with JSON: stdout, stderr, error, duration."""
    workdir = os.path.abspath(str(workdir))
    inputs_dir = os.path.join(workdir, "inputs")
    outputs_dir = os.path.join(workdir, "outputs")
    os.makedirs(inputs_dir, exist_ok=True)
    os.makedirs(outputs_dir, exist_ok=True)

    files = _inputs(inputs_dir)
    out = _Capture(max_output_chars)
    err = _Capture(max_output_chars)

    previous = (sys.stdout, sys.stderr, sys.stdin, sys.gettrace(), os.getcwd())
    started = time.monotonic()
    deadline = started + (float(deadline_ms) / 1000.0)
    error = None
    cause = ""
    timed_out = False

    sys.stdout, sys.stderr, sys.stdin = out, err, _NoStdin()
    sys.modules["musaed"] = _module(inputs_dir, outputs_dir, files)
    os.chdir(workdir)
    _network(bool(allow_network))

    script = os.path.join(workdir, "script.py")
    try:
        with open(script, "w", encoding="utf-8") as handle:
            handle.write(code)
    except OSError:
        pass

    print(_summary(files))
    print("---")

    try:
        sys.settrace(_watch(deadline))
        exec(compile(code, "<run_python>", "exec"), {"__name__": "__main__", "__file__": script})
    except SystemExit:
        pass
    except BaseException as failure:
        timed_out = isinstance(failure, TimeoutError)
        cause = _cause(failure, workdir, files)
        error = traceback.format_exc()
    finally:
        sys.settrace(previous[3])
        sys.stdout, sys.stderr, sys.stdin = previous[0], previous[1], previous[2]
        try:
            os.chdir(previous[4])
        except OSError:
            pass

    if error and len(error) > 4000:
        error = error[:2000] + "\n...\n" + error[-2000:]

    return json.dumps(
        {
            "stdout": out.getvalue(),
            "stderr": err.getvalue(),
            "error": error or "",
            "cause": cause,
            "duration_ms": int((time.monotonic() - started) * 1000),
            "dropped": out.dropped + err.dropped,
            "timed_out": timed_out,
            "inputs": [item["name"] for item in files],
        },
        ensure_ascii=False,
    )
