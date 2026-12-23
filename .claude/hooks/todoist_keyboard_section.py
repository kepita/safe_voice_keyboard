#!/usr/bin/env python3
"""Auto-approve Todoist task calls that stay inside one project.

The owner's to-do list for this app is the Todoist project "Keyboard", with
its sections (Typing, Auto Fix, Tech Debt…). Listing, adding, editing,
rescheduling, completing and reopening its tasks runs without a permission
prompt, in any of its sections; everything else (other projects, moving a
task out of the project, deleting, changing the sections or the project
itself, anything this script can't verify) falls through to the normal
prompt.

Used for two hook events (see .claude/settings.json):
- PreToolUse: approve the call if it provably stays in the project.
- PostToolUse: remember the IDs of the project's tasks and sections as they
  are seen, so calls that only give an ID can be approved later. The list
  lives in the temp directory, so a new session first lists the project's
  tasks or sections (approved) before it can use their IDs without a prompt.

The project is known by its ID: renaming it or its sections changes nothing
here. (The file keeps its first name, from when it covered one section.)
"""
import json
import os
import sys
import tempfile

PROJECT_ID = "6j4JP7846qrjjgj2"  # Keyboard
KNOWN_IDS = os.path.join(tempfile.gettempdir(), "todoist-keyboard-project-ids.json")


def load_known():
    """The project's tasks and sections seen so far: {"tasks": set, "sections": set}."""
    try:
        with open(KNOWN_IDS) as f:
            data = json.load(f)
        return {"tasks": set(data["tasks"]), "sections": set(data["sections"])}
    except (OSError, ValueError, KeyError, TypeError):
        return {"tasks": set(), "sections": set()}


def save_known(known):
    try:
        with open(KNOWN_IDS, "w") as f:
            json.dump({k: sorted(v) for k, v in known.items()}, f)
    except OSError:
        pass


def entries(value, key):
    """Yields every dict listed under ``key`` ("tasks", "sections") in a tool
    response, also inside text blocks that hold JSON. Doesn't look inside the
    entries: a task's own text is never read as data."""
    if isinstance(value, dict):
        for k, v in value.items():
            if k == key and isinstance(v, list):
                yield from (e for e in v if isinstance(e, dict))
            elif k in ("content", "text", "structuredContent"):
                yield from entries(v, key)
    elif isinstance(value, list):
        for v in value:
            yield from entries(v, key)
    elif isinstance(value, str) and value[:1] in "{[":
        try:
            yield from entries(json.loads(value), key)
        except ValueError:
            pass


def remember(tool, args, response, known):
    """Adds the project's tasks and sections in a response; drops tasks that left it."""
    for t in entries(response, "tasks"):
        if not t.get("id"):
            continue
        if t.get("projectId") == PROJECT_ID:
            known["tasks"].add(t["id"])
            if t.get("sectionId"):
                known["sections"].add(t["sectionId"])
        else:
            known["tasks"].discard(t["id"])
    # Sections don't say their project: only the ones listed for this project count.
    if tool == "find-sections" and args.get("projectId") == PROJECT_ID:
        known["sections"].update(s["id"] for s in entries(response, "sections") if s.get("id"))


def stays_in_project(task, known):
    """For add/update entries: no other project, section or parent."""
    return (
        task.get("projectId") in (None, PROJECT_ID)
        and (task.get("sectionId") is None or task["sectionId"] in known["sections"])
        and (task.get("parentId") is None or task["parentId"] in known["tasks"])
    )


def in_project(args, known):
    """True if a place is given (project, section or parent) and it is in the project."""
    return stays_in_project(args, known) and any(
        args.get(k) is not None for k in ("projectId", "sectionId", "parentId")
    )


def approved(tool, args, known):
    if tool == "find-sections":
        return args.get("projectId") == PROJECT_ID
    if tool == "find-tasks":
        return in_project(args, known) and not args.get("filterIdOrName") and not args.get("filter")
    if tool == "add-tasks":
        tasks = args.get("tasks") or []
        return bool(tasks) and all(in_project(t, known) for t in tasks)
    if tool in ("complete-tasks", "uncomplete-tasks"):
        ids = args.get("ids") or []
        return bool(ids) and all(i in known["tasks"] for i in ids)
    if tool in ("update-tasks", "reschedule-tasks"):
        tasks = args.get("tasks") or []
        return bool(tasks) and all(
            t.get("id") in known["tasks"] and stays_in_project(t, known) for t in tasks
        )
    return False


def main():
    try:
        data = json.load(sys.stdin)
    except ValueError:
        return
    tool = data.get("tool_name", "").rsplit("__", 1)[-1]
    args = data.get("tool_input") or {}
    known = load_known()

    if data.get("hook_event_name") == "PostToolUse":
        remember(tool, args, data.get("tool_response"), known)
        save_known(known)
        return

    if approved(tool, args, known):
        print(json.dumps({
            "hookSpecificOutput": {
                "hookEventName": "PreToolUse",
                "permissionDecision": "allow",
                "permissionDecisionReason": "Todoist call limited to the Keyboard project",
            }
        }))
    # Otherwise print nothing: the normal permission prompt decides.


if __name__ == "__main__":
    main()
