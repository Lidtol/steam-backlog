import { becauseText } from './similar';

describe('becauseText', () => {
  it('explica con los dos juegos que manda el servidor', () => {
    expect(becauseText(['Hades', 'Dead Cells'])).toBe('Porque se parece a Hades y Dead Cells');
  });

  it('con uno solo, sin «y»', () => {
    expect(becauseText(['Hades'])).toBe('Porque se parece a Hades');
  });

  it('sin juegos parecidos no dice nada', () => {
    expect(becauseText([])).toBe('');
  });
});
