// Run in the page console or through Ask Orion.
(() => {
  const read = () => document.querySelector("output").value;
  if (read() !== "0") return "initial";
  document.querySelector("#add").click();
  if (read() !== "1") return "increment";
  document.querySelector("#add").click();
  if (read() !== "2") return "repeat";
  document.querySelector("#reset").click();
  return read() === "0" ? "passed" : "reset";
})()
