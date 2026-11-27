import { friendText } from './friends';

describe('friendText', () => {
  it('cuenta sus juegos y los que tenéis en común', () => {
    expect(friendText({ games: 12, common: 5 })).toBe('12 juegos · 5 en común');
    expect(friendText({ games: 1, common: 1 })).toBe('1 juego · 1 en común');
  });

  it('dice si no compartís ninguno', () => {
    expect(friendText({ games: 8, common: 0 })).toBe('8 juegos · ninguno en común');
  });

  it('una biblioteca sin juegos es privada', () => {
    expect(friendText({ games: 0, common: 0 })).toBe('Biblioteca privada');
  });

  it('avisa si aún no se ha descargado', () => {
    expect(friendText({ games: null, common: 0 })).toBe('Aún no he descargado su biblioteca');
  });
});
