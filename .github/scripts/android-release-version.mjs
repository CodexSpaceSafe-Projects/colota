import { execFileSync } from "node:child_process"
import { appendFileSync, readFileSync } from "node:fs"

const gradleFile = "apps/mobile/android/app/build.gradle"
const stableVersion = /^(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)$/

function parseVersion(gradle) {
  const version = gradle.match(/^\s*versionName\s+"([^"]+)"\s*$/m)?.[1]
  const code = Number(gradle.match(/^\s*versionCode\s+(\d+)\s*$/m)?.[1])
  if (!stableVersion.test(version) || !Number.isInteger(code) || code < 1 || code > 2_100_000_000) {
    throw new Error("Set an Android versionName of the form X.Y.Z and a valid versionCode.")
  }
  return { version, code }
}

function compareVersions(left, right) {
  const rightParts = right.split(".").map(Number)
  return (
    left
      .split(".")
      .map(Number)
      .map((part, i) => part - rightParts[i])
      .find(Boolean) ?? 0
  )
}

function prepareRelease() {
  const { GITHUB_EVENT_NAME, GITHUB_REF, GITHUB_OUTPUT, GITHUB_REPOSITORY, PREVIOUS_SHA, PUBLISH_RELEASE } = process.env
  const currentSource = readFileSync(gradleFile, "utf8")
  const git = (...args) => execFileSync("git", args, { encoding: "utf8" }).trim()
  const tagPush = GITHUB_REF.startsWith("refs/tags/")

  if (GITHUB_EVENT_NAME === "push" && !tagPush) {
    if (!/^[a-f0-9]{40}$/.test(PREVIOUS_SHA) || /^0+$/.test(PREVIOUS_SHA)) {
      throw new Error("The previous main commit is required to validate a version bump.")
    }
    const previousSource = git("show", `${PREVIOUS_SHA}:${gradleFile}`)
    const previous = parseVersion(previousSource)
    const current = parseVersion(currentSource)
    if (current.code === previous.code && current.version === previous.version) {
      console.log("Android version is unchanged.")
      return
    }
    if (current.code <= previous.code || compareVersions(current.version, previous.version) <= 0) {
      throw new Error("Increase both Android versionCode and versionName to publish a release.")
    }
  }

  const { version, code } = parseVersion(currentSource)
  const tag = `v${version}`
  const output = `tag=${tag}\nversion=${version}\ncode=${code}\n`
  if (GITHUB_EVENT_NAME === "workflow_dispatch" && PUBLISH_RELEASE !== "true") {
    appendFileSync(GITHUB_OUTPUT, output)
    return
  }
  if (tagPush) {
    if (GITHUB_REF !== `refs/tags/${tag}`) throw new Error(`The tag must match versionName (${tag}).`)
    git("merge-base", "--is-ancestor", "HEAD", "origin/main")
  }

  const tags = execFileSync(
    "gh",
    [
      "api",
      "--paginate",
      `repos/${GITHUB_REPOSITORY}/releases`,
      "--jq",
      ".[] | select(.draft == false and .prerelease == false) | .tag_name"
    ],
    { encoding: "utf8" }
  )
    .trim()
    .split("\n")
  if (tags.includes(tag)) {
    console.log(`${tag} is already published.`)
    return
  }
  const latestTag = tags
    .filter((entry) => entry.startsWith("v") && stableVersion.test(entry.slice(1)))
    .sort((left, right) => compareVersions(right.slice(1), left.slice(1)))[0]
  if (latestTag) {
    const latest = parseVersion(git("show", `refs/tags/${latestTag}:${gradleFile}`))
    if (compareVersions(version, latestTag.slice(1)) <= 0 || code <= latest.code) {
      throw new Error(`The version name and code must be higher than the published release ${latestTag}.`)
    }
  }

  if (git("tag", "--list", tag) && git("rev-list", "-1", tag) !== git("rev-parse", "HEAD")) {
    throw new Error(`${tag} already points to a different commit.`)
  }
  appendFileSync(GITHUB_OUTPUT, output)
}

prepareRelease()
