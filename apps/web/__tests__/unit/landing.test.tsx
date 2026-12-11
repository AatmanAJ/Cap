import { JSDOM } from "jsdom";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it } from "vitest";
import { Landing } from "@/components/pages/landing/landing";
import { homepageCopy } from "@/data/homepage-copy";

function renderPage() {
	const html = renderToStaticMarkup(
		<Landing
			platform="Windows"
			download="/download/started?platform=windows"
			windows="/download/started?platform=windows"
			onDownload={() => {}}
			onPricing={() => {}}
			onPlay={() => {}}
			onImport={() => {}}
			importLoom={async () => {}}
			questions={homepageCopy.faq.items}
			testimonial={undefined}
		/>,
	);
	return JSDOM.fragment(html);
}

describe("landing page before hydration", () => {
	it("shows the selected edit and the comment at their respective times", () => {
		const page = renderPage();
		const positions = page.querySelectorAll<HTMLInputElement>(
			'input[aria-label="Recording position"]',
		);
		expect(Array.from(positions, ({ value, max }) => [value, max])).toEqual([
			["4", "12"],
			["8", "12"],
		]);
		expect(
			page.querySelectorAll('button[aria-label="Play recording"]'),
		).toHaveLength(2);
		const discussion = page.querySelector('[role="tabpanel"]');
		expect(discussion?.textContent).toContain("0:08");
		expect(discussion?.textContent).toContain(
			"Could the B sit clear of the petals?",
		);
	});

	it("keeps both downloads, local links and searchable answers available", () => {
		const page = renderPage();
		const links = Array.from(page.querySelectorAll("a"));
		const downloads = links.filter(
			(link) => link.textContent === "Download for Windows",
		);
		expect(downloads).toHaveLength(2);
		for (const link of downloads)
			expect(link.getAttribute("href")).toBe(
				"/download/started?platform=windows",
			);
		for (const link of links) {
			const href = link.getAttribute("href");
			if (href?.startsWith("#"))
				expect(page.querySelector(href), href).not.toBeNull();
		}
		const answers = page.querySelector("#faq");
		for (const { question, answer } of homepageCopy.faq.items) {
			expect(answers?.textContent).toContain(question);
			expect(answers?.textContent).toContain(answer);
		}
	});
});
