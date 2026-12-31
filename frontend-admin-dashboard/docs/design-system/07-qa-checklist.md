# 07. Before you merge

Open the page, not only the code. Look at it at 1440px and at 360px, with data and without.

## The page as a whole

- [ ] The title comes from `PageHeader`, once.
- [ ] There is one filled button, and it is the next thing a person should do.
- [ ] What is waiting or wrong stands above totals and charts.
- [ ] No number stands there twice.
- [ ] At most one row of tabs, at most one strip of numbers.
- [ ] It looks like the page next to it in the menu.

## The four states

- [ ] Loading: grey bars in the shape of what comes, nothing jumps when it arrives.
- [ ] Nothing yet: what belongs here, and how to add it.
- [ ] Nothing found: says what was searched and offers to clear it.
- [ ] Did not load: says so in the place where the thing would be, with "Try again".

## Look

- [ ] Colour only for what to press, what is good or bad, and what a chart shows.
- [ ] Titles without icons. No tiles, washes, coloured edges, capitals, emoji.
- [ ] Nothing in a card that is itself in a card.
- [ ] Controls in one row have one height.
- [ ] Try it with a yellow, a black and a pale brand colour: everything can still be read. Look at the
      words on filled buttons first.
- [ ] Nothing lies under the guides strip at the right.

## Words

- [ ] A principal understands every sentence. No codes, no "endpoint", no "successfully".
- [ ] Buttons say what will happen. Questions name what will be lost.
- [ ] Every text is in all seven language files.
- [ ] Dates, numbers and money come from `@/lib/formatters`.

## Use

- [ ] Everything can be reached and pressed with the keyboard, and you can see where you are.
- [ ] Fields have labels. A button that is only an icon has a name.
- [ ] A state is said in words, not by colour alone.
- [ ] Deleting and sending ask first, or can be undone.
- [ ] After saving, the page says what happened.

## Small screens and Arabic

- [ ] No sideways scrolling at 360px, except inside a table.
- [ ] The main action can be reached with a thumb.
- [ ] In Arabic the page is mirrored and arrows point the right way.

## Checks

- [ ] `node scripts/design-lint.mjs <changed files>` is clean.
- [ ] The type check and the tests of the feature pass.
- [ ] Pictures of the page, laptop and phone, are in the pull request.
