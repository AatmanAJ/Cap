import { memo, useId } from "react";

export const duration = 12;
export const zooms = [
	{ start: 0.7, end: 5.12, factor: 1.92 },
	{ start: 7.32, end: 10.92, factor: 1.66 },
] as const;
const sheetWidth = 1032;
const switchTime = 6.06;
const pitch = 1224;
const clamp = (n: number) => Math.max(0, Math.min(1, n));
function ease(time: number, start: number, end: number) {
	const t = clamp((time - start) / (end - start));
	return t * t * t * (10 + t * (6 * t - 15));
}

function spring(seconds: number) {
	if (seconds <= 0) return 0;
	if (seconds >= 0.62) return 1;
	const decay = 42.2 / (2 * 1.5);
	const frequency = Math.sqrt(decay ** 2 - 286 / 1.5);
	return (
		1 -
		Math.exp(-decay * seconds) *
			(Math.cosh(frequency * seconds) +
				(decay / frequency) * Math.sinh(frequency * seconds))
	);
}

function compose(time: number) {
	const resize =
		0.74 * ease(time, 0.97, 2.35) +
		0.22 * ease(time, 2.22, 3.74) +
		0.04 * ease(time, 3.8, 4);
	const reposition = 0.91 * ease(time, 8, 9.34) + 0.09 * ease(time, 9.34, 9.62);
	const reverse = time >= switchTime;
	const width = reverse ? 382 : 566 - 194 * resize;
	const height = width * 0.427;
	const left = reverse ? 472 + 178 * reposition : 210;
	const top = 216 - height / 2;
	const edge = reverse ? left : left + width;
	const grab = zooms[reverse ? 1 : 0].start;
	const release = reverse ? 9.89 : 4.32;
	const pressed = time >= grab && time < release;
	const arrival = reverse ? ease(time, 6.26, grab) : ease(time, 0, grab);
	const exit = ease(time, release, release + 0.87);
	const x =
		edge +
		(reverse ? 335 : -410) * (1 - arrival) +
		(reverse ? 240 : 208) * exit;
	const y =
		top +
		height +
		(reverse ? -124 : -186) * (1 - arrival) +
		Math.sin(arrival * Math.PI) * (reverse ? -53 : 65) +
		exit * 31 -
		Math.sin(exit * Math.PI) * 42;
	return {
		width,
		height,
		left,
		top,
		edge,
		reverse,
		pressed,
		x,
		y,
		grab,
		release,
	};
}

const Print = memo(function Print({ reverse }: { reverse: boolean }) {
	const ink = reverse ? "#edf4ff" : "var(--ink)";
	const textX = reverse ? 70 : 48;
	return (
		<svg
			aria-hidden="true"
			x={124}
			y={34}
			width={sheetWidth}
			height={364}
			viewBox="0 0 1032 364"
			fill={ink}
			overflow="hidden"
		>
			<rect
				width={sheetWidth}
				height={364}
				fill={reverse ? "#0b2365" : "var(--print)"}
			/>
			<image
				href="/landing/Bloom.svg"
				x={reverse ? -140 : 454}
				y={-135}
				width={670}
				height={670}
			/>
			<g transform={`translate(${reverse ? 526 : 0} 0)`} className="imprint">
				<path
					d={`M${textX} 56h390 M${textX} 310h390`}
					stroke={ink}
					strokeWidth=".8"
					opacity=".55"
				/>
				<g transform={`translate(${textX + 9} 34)`}>
					{[0, 45, 90, 135, 180, 225, 270, 315].map((angle) => (
						<ellipse
							key={angle}
							rx="2.2"
							ry="5.5"
							cy="-5"
							transform={`rotate(${angle})`}
						/>
					))}
				</g>
				<text x={textX + 28} y={38}>
					FORM STUDIES
				</text>
				<text x={textX + 390} textAnchor="end" y={38}>
					PLATE {reverse ? "02" : "01"} / 02
				</text>
				<text x={textX} y={339}>
					BOTANICAL SERIES
				</text>
				{["#adc9ff", "#4785ff", "#1647b9", "#091e59"].map((color, i) => (
					<rect
						key={color}
						x={textX + 304 + 22 * i}
						y="327"
						width="20"
						height="13"
						fill={color}
						stroke={reverse ? "#fff5" : "none"}
					/>
				))}
			</g>
		</svg>
	);
});

function Selection({
	time,
	frame,
}: {
	time: number;
	frame: ReturnType<typeof compose>;
}) {
	const { left, top, width, height, edge, reverse, pressed, grab, release } =
		frame;
	const ink = reverse ? "#bae0ff" : "var(--selection)";
	const guide = reverse ? "#b5e7ff" : "var(--selection)";
	const end = top + height;
	const snapped = time >= (reverse ? 9.61 : 3.99);
	const gap = reverse ? edge - 618 : 614 - edge;
	const tip = clamp((time - grab) / 0.45);
	return (
		<g opacity={1 - ease(time, release + 0.23, release + 0.55)}>
			{pressed && (
				<>
					<path
						d={`M${edge} 0V432 M124 ${end}H1156`}
						stroke={snapped ? guide : ink}
						strokeWidth=".9"
						strokeDasharray={snapped ? undefined : "4 4"}
						opacity={snapped ? 1 : 0.68}
					/>
					{gap > 5 && (
						<g transform={`translate(${reverse ? 618 : edge} 217)`}>
							<path
								stroke={guide}
								fill="none"
								d={`M0 -4v8M0 0h${gap}m0 -4v8`}
							/>
							<rect
								x={gap / 2 - 14}
								y="-27"
								width="28"
								height="18"
								fill="#1655c7"
								rx="4"
							/>
							<text
								className="dimension"
								y="-14"
								x={gap / 2}
								textAnchor="middle"
								fill="white"
							>
								{Math.round(gap)}
							</text>
						</g>
					)}
				</>
			)}
			<rect
				x={left}
				y={top}
				height={height}
				width={width}
				stroke={ink}
				strokeWidth="1.5"
				fill="none"
			/>
			{[top, end].flatMap((y) =>
				[left, left + width].map((x) => (
					<rect
						key={`${x === left}-${y === top}`}
						width="8"
						height="8"
						x={x - 4}
						y={y - 4}
						fill={pressed && x === edge && y === end ? ink : "white"}
						stroke={ink}
						strokeWidth="1.5"
					/>
				)),
			)}
			{pressed && (
				<>
					<circle
						cx={edge}
						cy={end}
						r={8 + 28 * tip}
						stroke={ink}
						fill="none"
						strokeWidth="2"
						opacity={1 - tip}
					/>
					<g
						transform={`translate(${reverse ? edge + 105 : edge - 106} ${end + 10})`}
					>
						<rect x="-40" width="80" height="21" rx="5" fill="#185fe5" />
						<text
							className="dimension"
							textAnchor="middle"
							y="14.5"
							fill="white"
						>
							{Math.round(width)} × {Math.round(height)}
						</text>
					</g>
				</>
			)}
		</g>
	);
}

function Board({
	time,
	reverse,
	annotated,
}: {
	time: number;
	reverse: boolean;
	annotated: boolean;
}) {
	const active = reverse === time >= switchTime;
	const frame = compose(active ? time : reverse ? switchTime : 5);
	const { width, height, left, top } = frame;
	return (
		<g transform={`translate(${reverse ? pitch : 0} 0)`}>
			<rect
				className="paper-shadow"
				x="124"
				y="34"
				width={sheetWidth}
				height="364"
			/>
			<Print reverse={reverse} />
			<text
				x={left + 7}
				y={top + height * 0.915}
				fontSize={(width - 15) / 2.025}
				fill={reverse ? "white" : "var(--ink)"}
			>
				Bloom
			</text>
			{active && <Selection time={time} frame={frame} />}
			{reverse && annotated && time === 8 && (
				<path
					className="annotation"
					pathLength="1"
					d="M527 269C491 280 462 254 462 216C463 173 501 149 535 162C568 175 564 243 535 262C508 280 485 269 475 260"
					fill="none"
					stroke="#fff"
					strokeLinecap="round"
					strokeWidth="5"
				/>
			)}
		</g>
	);
}

type FrameProps = {
	time: number;
	reduced?: boolean;
	annotated?: boolean;
	format?: "phone" | "viewer" | "modes" | "desktop";
	crop?: number;
};

export function Artwork({
	time,
	reduced = false,
	annotated = false,
	format = "desktop",
	crop = 1,
}: FrameProps) {
	const id = useId();
	const { reverse, x, y, grab, pressed } = compose(time);
	const region = zooms[reverse ? 1 : 0];
	const pull = reduced
		? 0
		: spring(time - region.start) - spring(time - region.end + 0.62);
	const pan = reduced ? Number(reverse) : ease(time, 5.56, 6.56);
	const compact = format === "phone" || format === "viewer";
	const width = compact ? 1120 : 1280;
	const height =
		format === "viewer"
			? 794
			: format === "phone"
				? 620
				: format === "modes"
					? 680
					: 432;
	const settle = reverse ? ease(time, 8, 9.56) : ease(time, 1.73, 3.68);
	const travel = compose(Math.max(grab, time - 0.13 * (1 - settle)));
	const zoom =
		crop * (1 + (region.factor - 1 - (reverse ? 0.22 : 0.76) * settle) * pull);
	const offset = compact ? 12 : 110;
	const follow = reverse
		? travel.edge + 114
		: travel.edge + (offset * settle - 12 * (1 - settle)) / zoom;
	const resting =
		!reverse && reduced && (format === "desktop" || format === "phone")
			? 582 + offset
			: 640;
	const center = resting + pitch * pan + (follow - resting) * pull;
	const centerY = 216 + (travel.height / 2 - 60) * (1 - settle) * pull;
	const pointerX = x + (reverse ? pitch : 0);
	const press = pressed ? spring(time - grab) : 0;
	const cursorOpacity =
		1 - ease(time, 5.1, 5.7) + ease(time, 6.19, 6.65) - ease(time, 10.7, 11.52);
	return (
		<svg
			role="img"
			aria-label={
				reverse
					? "Bloom on blue. Move the B clear of the petals."
					: "Resizing the Bloom lettering beside the blue petals."
			}
			className="art"
			viewBox={`0 0 ${width} ${height}`}
			preserveAspectRatio="xMidYMid slice"
		>
			<defs>
				<pattern
					id={id}
					x="0"
					y="0"
					width="18"
					height="18"
					patternUnits="userSpaceOnUse"
				>
					<circle cx="1" cy="1" r=".85" fill="currentColor" opacity=".15" />
				</pattern>
			</defs>
			<g
				transform={`translate(${width / 2} ${height / 2}) scale(${zoom}) translate(${-center} ${-centerY})`}
			>
				<rect
					x="-1024"
					y="-800"
					width="4096"
					height="2048"
					fill={`url(#${id})`}
				/>
				{pan < 1 && <Board time={time} reverse={false} annotated={annotated} />}
				{pan > 0 && <Board time={time} reverse annotated={annotated} />}
				<g
					transform={`translate(${pointerX} ${y}) scale(${((1 - 0.19 * press) * (compact ? 1.8 : 1)) / Math.sqrt(zoom)})`}
					opacity={cursorOpacity}
				>
					<path
						className="pointer"
						d="M0 0 6 30 12 19 26 18Z"
						fill="#090d17"
						stroke="white"
						strokeWidth="2.5"
						strokeLinejoin="round"
					/>
				</g>
			</g>
		</svg>
	);
}

const sampleTimes = Array.from(
	{ length: duration },
	(_, second) => second + 0.5,
);
export const Filmstrip = memo(function Filmstrip() {
	return (
		<div aria-hidden="true" className="filmstrip">
			{sampleTimes.map((time) => (
				<Artwork key={time} time={time} />
			))}
		</div>
	);
});
